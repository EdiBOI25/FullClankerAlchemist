package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.application.ChatHistoryService;
import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.exception.ItemGenerationException;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonContent;
import reactor.core.publisher.Flux;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@code POST /chat} as server-sent events over real HTTP, on a file database without a test transaction. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "chat.stream.heartbeat=100ms")
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatStreamTest {

	private static final HttpClient client = HttpClient.newHttpClient();

	@TempDir
	static Path temporaryDirectory;

	@LocalServerPort
	private int port;

	@MockitoBean
	private ChatModel chatModel;

	@MockitoBean
	private ItemGenerator generator;

	@MockitoSpyBean
	private ChatHistoryService chatHistory;

	@Autowired
	private FindChatHistory findHistory;

	@Autowired
	private JdbcTemplate jdbc;

	/** Opened by a test to let a held stream finish. */
	private final CountDownLatch release = new CountDownLatch(1);

	/** The requests this test sent. */
	private final List<CompletableFuture<HttpResponse<String>>> inFlight = new CopyOnWriteArrayList<>();

	/** One server-sent event: its name and data. */
	record Event(String name, String data) {
	}

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("chat-stream.db") + "?foreign_keys=true");
	}

	@BeforeEach
	void startWithNoStoredChat() {
		jdbc.update("delete from chat_message");
		when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
	}

	@AfterEach
	void releaseHeldStreamsAndWaitForThem() {
		release.countDown();
		inFlight.forEach(request -> request.handle((response, failure) -> response)
				.completeOnTimeout(null, 10, TimeUnit.SECONDS).join());
	}

	@Test
	void replyStreamsAsTokensThenDone() throws Exception {
		streams("Fire and ", "water make ", "steam.");

		HttpResponse<String> response = stream(TestPlayer.USERNAME, "what makes steam?");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValueSatisfying(
				type -> assertThat(MediaType.parseMediaType(type).isCompatibleWith(MediaType.TEXT_EVENT_STREAM)).isTrue());
		assertThat(events(response)).extracting(Event::name, Event::data).containsExactly(
				tuple("token", "Fire and "), tuple("token", "water make "), tuple("token", "steam."), tuple("done", ""));
	}

	/** reason: guard; SSE clients drop one space after {@code data:}, so the server must write one. */
	@Test
	void tokensKeepLeadingSpacesAndLineBreaks() throws Exception {
		streams("Fire and", " water", "\n make\n steam.");

		assertThat(events(stream(TestPlayer.USERNAME, "what makes steam?"))).extracting(Event::data)
				.containsExactly("Fire and", " water", "\n make\n steam.", "");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void fullStreamIsRememberedAndLoggedAsStreamed(CapturedOutput output) throws Exception {
		streams("Fire and ", "water make steam.");

		stream(TestPlayer.USERNAME, "what makes steam?");

		assertThat(storedTexts()).containsExactly("what makes steam?", "Fire and water make steam.");
		assertThat(output.getOut()).contains("Chat message from player (tone=FRIENDLY, toolCalls=0, refusedToolCalls=0, combineRan=false, outcome=ok, duration=")
				.containsPattern("outcome=ok, duration=\\d+ ms, streamed=true\\)");
	}

	@Test
	void thinkingIsNotStreamed() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
				response(AssistantMessage.builder().part(ReasoningPart.of("Let me think about fire...")).build()),
				response(AssistantMessage.builder().part(TextPart.of("Hello, alchemist!")).build())));

		assertThat(events(stream(TestPlayer.USERNAME, "hi"))).extracting(Event::name, Event::data)
				.containsExactly(tuple("token", "Hello, alchemist!"), tuple("done", ""));
	}

	@Test
	void modelIsCalledOffTheRequestThread() throws Exception {
		AtomicReference<String> thread = new AtomicReference<>();
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> {
			thread.set(Thread.currentThread().getName());
			return Flux.just(response(text("Hello!")));
		});

		stream(TestPlayer.USERNAME, "hi");

		assertThat(thread.get()).startsWith("boundedElastic");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void blankReplyIsNotRememberedAndLoggedAsFailed(CapturedOutput output) throws Exception {
		streams("  ");

		streamAsync(TestPlayer.USERNAME, "hi").handle((response, failure) -> response).get(10, TimeUnit.SECONDS);

		assertThat(storedTexts()).isEmpty();
		assertThat(output.getOut()).containsPattern("outcome=failed, duration=\\d+ ms, streamed=true\\)");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void historyReadFailureIsAnOrdinaryErrorThatReleasesTheLock(CapturedOutput output) throws Exception {
		doThrow(new DataAccessResourceFailureException("database is locked")).doCallRealMethod()
				.when(chatHistory).historyOf(anyString());
		streams("Hello!");

		assertThat(stream(TestPlayer.USERNAME, "hi").statusCode()).isEqualTo(500);
		assertThat(output.getOut()).containsPattern("outcome=failed, duration=\\d+ ms, streamed=true\\)");

		assertThat(stream(TestPlayer.USERNAME, "hi again").statusCode()).isEqualTo(200);
	}

	/** reason: the release before {@code done} is too quick to observe over HTTP, so this checks the release itself. */
	@Test
	void eachStreamReleasesTheLock() throws Exception {
		streams("Hello!");

		for (int i = 0; i < 20; i++) {
			HttpResponse<String> response = stream(TestPlayer.USERNAME, "hi " + i);
			assertThat(response.statusCode()).as("message %d", i).isEqualTo(200);
			assertThat(events(response)).extracting(Event::name).last().isEqualTo("done");
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void modelFailureMidStreamEndsWithAnErrorEvent(CapturedOutput output) throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> Flux.just(response(text("Fire")))
				.concatWith(Flux.error(new RuntimeException("Failed to generate content"))));

		List<Event> events = events(stream(TestPlayer.USERNAME, "hi"));

		assertThat(events).extracting(Event::name).containsExactly("token", "error");
		JsonContent problem = new JsonContent(events.getLast().data());
		assertThat(problem).extractingPath("$.status").isEqualTo(502);
		assertThat(problem).extractingPath("$.detail").isEqualTo("Chat model failed, try again later");
		assertThat(problem).extractingPath("$.combined").asArray().isEmpty();
		assertThat(storedTexts()).isEmpty();
		assertThat(output.getOut()).containsPattern("outcome=failed, duration=\\d+ ms, streamed=true\\)");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void failedStreamIsLoggedByTheAppAlone(CapturedOutput output) throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> Flux.error(new RuntimeException("Failed to generate content")));

		events(stream(TestPlayer.USERNAME, "hi"));

		assertThat(output.getAll()).contains("Chat failed").doesNotContain("Aggregation Error");
	}

	/** reason: guard; the 502 body's `combined` keeps a combine made before the model failed (ADR-0014). */
	@Test
	void modelFailureAfterACombineEndsWithAnErrorEventThatKeepsTheCombine() throws Exception {
		when(generator.generate(anyString(), anyString(), any())).thenReturn(new GeneratedItem("Mud", "🟤", List.of("solid", "wet")));
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(toolCall("combine", "{\"a\":\"water\",\"b\":\"earth\"}"))))
				.thenReturn(Flux.error(new RuntimeException("Failed to generate content")));

		List<Event> events = events(stream(TestPlayer.USERNAME, "combine water and earth"));

		assertThat(events).extracting(Event::name).containsExactly("status", "combined", "error");
		JsonContent problem = new JsonContent(events.getLast().data());
		assertThat(problem).extractingPath("$.status").isEqualTo(502);
		assertThat(problem).extractingPath("$.combined[0].item.name").isEqualTo("Mud");
	}

	@Test
	void blankReplyEndsWithAnErrorEvent() throws Exception {
		streams("  ");

		List<Event> events = events(stream(TestPlayer.USERNAME, "hi"));

		assertThat(events).extracting(Event::name).containsExactly("token", "error");
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.status").isEqualTo(502);
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.detail")
				.isEqualTo("Chat model returned no reply, try again later");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void saveFailureEndsWithAServerErrorEventLoggedAsAnError(CapturedOutput output) throws Exception {
		doThrow(new DataAccessResourceFailureException("database is locked"))
				.when(chatHistory).remember(anyString(), anyString(), anyString());
		streams("Hello!");

		List<Event> events = events(stream(TestPlayer.USERNAME, "hi"));

		assertThat(events).extracting(Event::name).containsExactly("token", "error");
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.status").isEqualTo(500);
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.detail").isEqualTo("Chat failed, try again later");
		assertThat(output.getOut()).containsPattern("ERROR .* Chat stream failed")
				.containsPattern("outcome=failed, duration=\\d+ ms, streamed=true\\)");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void illegalArgumentMidStreamIsAServerErrorNotABadRequest(CapturedOutput output) throws Exception {
		doThrow(new IllegalArgumentException("internal detail")).when(chatHistory).remember(anyString(), anyString(), anyString());
		streams("Hello!");

		List<Event> events = events(stream(TestPlayer.USERNAME, "hi"));

		assertThat(events).extracting(Event::name).containsExactly("token", "error");
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.status").isEqualTo(500);
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.detail").isEqualTo("Chat failed, try again later");
		assertThat(output.getOut()).containsPattern("outcome=failed, duration=\\d+ ms, streamed=true\\)");
	}

	@Test
	void eachFailedStreamReleasesTheLock() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> Flux.error(new RuntimeException("Failed to generate content")));

		for (int i = 0; i < 10; i++) {
			HttpResponse<String> response = stream(TestPlayer.USERNAME, "hi " + i);
			assertThat(response.statusCode()).as("message %d", i).isEqualTo(200);
			assertThat(events(response)).extracting(Event::name).as("message %d", i).containsExactly("error");
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void replyCutAtTheOutputTokenCapIsLoggedAndStillDone(CapturedOutput output) throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> Flux.just(
				response(text("Fire and water")),
				new ChatResponse(List.of(new Generation(text(" make"), ChatGenerationMetadata.builder().finishReason("MAX_TOKENS").build())))));

		assertThat(events(stream(TestPlayer.USERNAME, "hi"))).extracting(Event::name).containsExactly("token", "token", "done");
		assertThat(output.getOut()).contains("Chat reply hit the output token cap (finishReason=MAX_TOKENS)");
	}

	@Test
	void toolRoundStreamsItsStatusAndCombineBetweenTokens() throws Exception {
		when(generator.generate("fire", "water", List.of())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(text("Let me combine those.")), response(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"))))
				.thenReturn(Flux.just(response(text("You made ")), response(text("Steam!"))));

		List<Event> events = events(stream(TestPlayer.USERNAME, "combine fire and water"));

		assertThat(events).extracting(Event::name).containsExactly("token", "status", "combined", "token", "token", "done");
		assertThat(events.get(1).data()).isEqualTo("combining fire + water");
		assertThat(new JsonContent(events.get(2).data())).extractingPath("$.item.name").isEqualTo("Steam");
		assertThat(storedTexts()).containsExactly("combine fire and water", "You made Steam!");
	}

	/** reason: the test properties point Qdrant and Ollama at port 1, so the real search fails. */
	@Test
	void searchWhileTheIndexIsDownReachesTheModelAsAnErrorAndTheReplyStillStreams() throws Exception {
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(toolCall("search_items",
						"{\"query\":\"something to put out a fire\",\"scope\":\"all\"}"))))
				.thenReturn(Flux.just(response(text("I can't search right now, ")), response(text("but water puts out fire."))));

		List<Event> events = events(stream(TestPlayer.USERNAME, "do I have anything that could put out a fire?"));

		assertThat(events).extracting(Event::name, Event::data).containsExactly(
				tuple("status", "searching for something to put out a fire"),
				tuple("token", "I can't search right now, "), tuple("token", "but water puts out fire."), tuple("done", ""));
		ArgumentCaptor<Prompt> prompts = ArgumentCaptor.forClass(Prompt.class);
		verify(chatModel, times(2)).stream(prompts.capture());
		assertThat(prompts.getAllValues().get(1).getInstructions())
				.filteredOn(ToolResponseMessage.class::isInstance)
				.flatExtracting(message -> ((ToolResponseMessage) message).getResponses())
				.extracting(ToolResponse::name, ToolResponse::responseData)
				.containsExactly(tuple("search_items", "{\"error\":\"Item search is unavailable. "
						+ "Don't search again for this message; use list_items instead\"}"));
	}

	@Test
	void toolCallLimitEndsWithAnErrorEventWithoutTheLimitText() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> Flux.just(response(toolCall("list_items", "{}"))));

		List<Event> events = events(stream(TestPlayer.USERNAME, "list my items again and again"));

		assertThat(events).extracting(Event::name).containsExactly("status", "status", "status", "status", "status", "error");
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.status").isEqualTo(502);
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.detail")
				.isEqualTo("Chat model made too many tool calls, try again later");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void toolFailureEndsWithAServerErrorEvent(CapturedOutput output) throws Exception {
		when(generator.generate(anyString(), anyString(), any())).thenThrow(new IllegalStateException("unexpected"));
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(toolCall("combine", "{\"a\":\"earth\",\"b\":\"air\"}"))))
				.thenReturn(Flux.just(response(text("never sent"))));

		List<Event> events = events(stream(TestPlayer.USERNAME, "combine earth and air"));

		assertThat(events).extracting(Event::name).containsExactly("status", "error");
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.status").isEqualTo(500);
		assertThat(output.getOut()).contains("Chat tool failed");
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "  "})
	void blankFinalRoundAfterAToolStepEndsWithAnErrorEvent(String finalText) throws Exception {
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(text("Let me look.")), response(toolCall("list_items", "{}"))))
				.thenReturn(Flux.just(response(text(finalText))));

		List<Event> events = events(stream(TestPlayer.USERNAME, "what do I have?"));

		assertThat(events.getLast().name()).isEqualTo("error");
		assertThat(new JsonContent(events.getLast().data())).extractingPath("$.status").isEqualTo(502);
		assertThat(storedTexts()).isEmpty();
	}

	@Test
	void heartbeatCommentsFlowWhileTheModelIsSlowAndTheStreamStillEnds() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> Flux.just(
				response(text("Fire ")), response(text("and ")), response(text("water."))).delayElements(Duration.ofMillis(150)));

		HttpResponse<String> response = stream(TestPlayer.USERNAME, "hi");

		assertThat(response.body().lines()).anyMatch(line -> line.startsWith(":"));
		assertThat(events(response)).extracting(Event::name).containsExactly("token", "token", "token", "done");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void disconnectDuringAHeldModelCallFreesTheLockAndStoresNothing(CapturedOutput output) throws Exception {
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(text("Hello"))).concatWith(Flux.never()))
				.thenReturn(Flux.just(response(text("Hello again!"))));

		disconnectAfter("event:token", "hi");

		assertThat(eventsOnceAccepted("hi again")).extracting(Event::name).containsExactly("token", "done");
		assertThat(storedTexts()).containsExactly("hi again", "Hello again!");
		assertThat(output.getOut()).containsPattern("outcome=cancelled, duration=\\d+ ms, streamed=true\\)");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void disconnectDuringACombineInterruptsItAndStoresNothing(CapturedOutput output) throws Exception {
		CountDownLatch interrupted = new CountDownLatch(1);
		when(generator.generate(anyString(), anyString(), any())).thenAnswer(invocation -> {
			try {
				release.await(10, TimeUnit.SECONDS);
			} catch (InterruptedException exception) {
				interrupted.countDown();
			}
			throw new ItemGenerationException("AI call failed for earth + air");
		});
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(toolCall("combine", "{\"a\":\"earth\",\"b\":\"air\"}"))))
				.thenReturn(Flux.just(response(text("Hello again!"))));

		disconnectAfter("event:status", "combine earth and air");

		assertThat(interrupted.await(5, TimeUnit.SECONDS)).as("the running combine was interrupted").isTrue();
		assertThat(eventsOnceAccepted("hi again")).extracting(Event::name).containsExactly("token", "done");
		assertThat(storedTexts()).containsExactly("hi again", "Hello again!");
		assertThat(output.getOut()).containsPattern("outcome=cancelled, duration=\\d+ ms, streamed=true\\)")
				.doesNotContain("onErrorDropped");
	}

	/** Sends a stream request as a raw HTTP client and drops the connection once the line arrives. */
	private void disconnectAfter(String linePrefix, String message) throws Exception {
		String body = "{\"message\":\"" + message + "\"}";
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout(10_000);
			socket.getOutputStream().write(("POST /chat HTTP/1.1\r\nHost: localhost\r\n"
					+ "Authorization: " + TestPlayer.basicAuth(TestPlayer.USERNAME) + "\r\n"
					+ "Accept: text/event-stream\r\nContent-Type: application/json\r\n"
					+ "Content-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + body)
					.getBytes(StandardCharsets.UTF_8));
			BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
			String line = reader.readLine();
			while (line != null && !line.startsWith(linePrefix)) {
				line = reader.readLine();
			}
			assertThat(line).as("%s arrived before the disconnect", linePrefix).isNotNull();
		}
	}

	/** The events of the first stream request that isn't rejected as busy, tried for up to 5 seconds. */
	private List<Event> eventsOnceAccepted(String message) throws Exception {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		HttpResponse<String> response = stream(TestPlayer.USERNAME, message);
		while (response.statusCode() == 409 && System.nanoTime() < deadline) {
			Thread.sleep(50);
			response = stream(TestPlayer.USERNAME, message);
		}
		assertThat(response.statusCode()).as("accepted once the lock was freed").isEqualTo(200);
		return events(response);
	}

	@Test
	void streamedResponseTurnsOffProxyBuffering() throws Exception {
		streams("Hello!");

		assertThat(stream(TestPlayer.USERNAME, "hi").headers().firstValue("X-Accel-Buffering")).hasValue("no");
	}

	/** reason: guard; the JSON path keeps working, and only the stream turns off proxy buffering. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void withoutTheEventStreamAcceptHeaderTheReplyIsJson(CapturedOutput output) throws Exception {
		when(chatModel.call(any(Prompt.class))).thenReturn(response(text("Hello, alchemist!")));

		for (String accept : new String[] {null, "*/*", MediaType.APPLICATION_JSON_VALUE}) {
			HttpResponse<String> response = send(chatRequest(TestPlayer.USERNAME, "hi", accept)).get(10, TimeUnit.SECONDS);

			assertThat(response.statusCode()).as("Accept %s", accept).isEqualTo(200);
			assertThat(new JsonContent(response.body())).extractingPath("$.reply").isEqualTo("Hello, alchemist!");
			assertThat(response.headers().firstValue("X-Accel-Buffering")).isEmpty();
		}
		assertThat(output.getOut()).containsPattern("outcome=ok, duration=\\d+ ms, streamed=false\\)");
	}

	/** reason: guard; validation answers before any stream starts. */
	@Test
	void invalidMessageIsABadRequestBeforeAnyStream() throws Exception {
		HttpResponse<String> response = send(chatRequest(TestPlayer.USERNAME, "", MediaType.TEXT_EVENT_STREAM_VALUE))
				.get(10, TimeUnit.SECONDS);

		assertThat(response.statusCode()).isEqualTo(400);
		assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
	}

	/** reason: guard; every kind of bad request answers before any stream starts. */
	@ParameterizedTest
	@MethodSource("badBodies")
	void badBodyIsABadRequestBeforeAnyStream(String body) throws Exception {
		HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat"))
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(TestPlayer.USERNAME))
				.header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
				.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
				.POST(HttpRequest.BodyPublishers.ofString(body))).get(10, TimeUnit.SECONDS);

		assertThat(response.statusCode()).isEqualTo(400);
		assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
	}

	static Stream<String> badBodies() {
		return Stream.of("{\"message\":\"" + "a".repeat(301) + "\"}", "{\"message\":\"hi\",\"tone\":\"grumpy\"}", "not json");
	}

	/** reason: guard; a missing login answers before any stream starts. */
	@Test
	void missingLoginIsUnauthorizedBeforeAnyStream() throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat"))
				.header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
				.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
				.POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"hi\"}"));

		assertThat(send(request).get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(401);
	}

	/** reason: guard; the JSON reply and DELETE /chat share the stream's lock. */
	@Test
	void jsonMessageAndClearingWhileOneStreamsAreBusy() throws Exception {
		CountDownLatch modelCalled = new CountDownLatch(1);
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> {
			modelCalled.countDown();
			release.await(10, TimeUnit.SECONDS);
			return Flux.just(response(text("first reply")));
		});
		CompletableFuture<HttpResponse<String>> first = streamAsync(TestPlayer.USERNAME, "first");
		assertThat(modelCalled.await(10, TimeUnit.SECONDS)).as("the held stream started").isTrue();

		HttpResponse<String> json = send(chatRequest(TestPlayer.USERNAME, "second", null)).get(10, TimeUnit.SECONDS);
		HttpResponse<String> clear = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat"))
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(TestPlayer.USERNAME))
				.DELETE()).get(10, TimeUnit.SECONDS);

		assertThat(json.statusCode()).isEqualTo(409);
		assertThat(clear.statusCode()).isEqualTo(409);
		release.countDown();
		assertThat(events(first.get(10, TimeUnit.SECONDS))).extracting(Event::name).containsExactly("token", "done");
	}

	@Test
	void secondMessageWhileOneStreamsIsBusyBeforeAnyStream() throws Exception {
		CountDownLatch modelCalled = new CountDownLatch(1);
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation -> {
			modelCalled.countDown();
			release.await(10, TimeUnit.SECONDS);
			return Flux.just(response(text("first reply")));
		});
		CompletableFuture<HttpResponse<String>> first = streamAsync(TestPlayer.USERNAME, "first");
		assertThat(modelCalled.await(10, TimeUnit.SECONDS)).as("the held stream started").isTrue();

		HttpResponse<String> second = stream(TestPlayer.USERNAME, "second");

		assertThat(second.statusCode()).isEqualTo(409);
		assertThat(second.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		release.countDown();
		assertThat(events(first.get(10, TimeUnit.SECONDS))).extracting(Event::name).containsExactly("token", "done");
	}

	/** The model streams each text as one chunk, on every call. */
	private void streams(String... texts) {
		when(chatModel.stream(any(Prompt.class))).thenAnswer(invocation ->
				Flux.fromArray(texts).map(text -> response(text(text))));
	}

	private List<String> storedTexts() {
		return findHistory.historyOf(TestPlayer.USERNAME).stream().map(ChatEntry::content).toList();
	}

	private HttpResponse<String> stream(String username, String message) throws Exception {
		return streamAsync(username, message).get(10, TimeUnit.SECONDS);
	}

	private CompletableFuture<HttpResponse<String>> streamAsync(String username, String message) {
		return send(chatRequest(username, message, MediaType.TEXT_EVENT_STREAM_VALUE));
	}

	private HttpRequest.Builder chatRequest(String username, String message, String accept) {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat"))
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(username))
				.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
				.POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"" + message + "\"}"));
		return accept == null ? request : request.header(HttpHeaders.ACCEPT, accept);
	}

	private CompletableFuture<HttpResponse<String>> send(HttpRequest.Builder request) {
		CompletableFuture<HttpResponse<String>> response = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
		inFlight.add(response);
		return response;
	}

	/** The events of a server-sent event stream, comment lines left out. */
	static List<Event> events(HttpResponse<String> response) {
		List<Event> events = new ArrayList<>();
		for (String block : response.body().split("\n\n")) {
			String name = "message";
			List<String> data = new ArrayList<>();
			boolean hasData = false;
			for (String line : block.split("\n")) {
				if (line.startsWith("event:")) {
					name = line.substring("event:".length()).strip();
				} else if (line.startsWith("data:")) {
					String value = line.substring("data:".length());
					data.add(value.startsWith(" ") ? value.substring(1) : value);
					hasData = true;
				}
			}
			if (hasData) {
				events.add(new Event(name, String.join("\n", data)));
			}
		}
		return events;
	}

	private static ChatResponse response(AssistantMessage message) {
		return new ChatResponse(List.of(new Generation(message)));
	}

	private static AssistantMessage text(String text) {
		return AssistantMessage.builder().content(text).build();
	}

	private static AssistantMessage toolCall(String name, String arguments) {
		return AssistantMessage.builder().content("")
				.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", name, arguments)))
				.build();
	}

}

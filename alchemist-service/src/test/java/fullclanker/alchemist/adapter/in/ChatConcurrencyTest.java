package fullclanker.alchemist.adapter.in;

import com.zaxxer.hikari.HikariDataSource;
import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.application.ChatHistoryService;
import fullclanker.alchemist.domain.model.ChatMessage;
import fullclanker.alchemist.domain.port.in.FindUserId;
import fullclanker.alchemist.domain.port.out.ChatMessageRepository;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Real HTTP requests at once, on a file database without a test transaction. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatConcurrencyTest {

	private static final String BUSY = "Another chat request of yours is still running; try again when it finishes.";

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
	private ChatMessageRepository storedMessages;

	@Autowired
	private FindUserId users;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private HikariDataSource dataSource;

	/** Opened by a test to let a held call finish. */
	private final CountDownLatch release = new CountDownLatch(1);

	/** The requests this test sent. */
	private final List<CompletableFuture<HttpResponse<String>>> inFlight = new CopyOnWriteArrayList<>();

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("chat-concurrency.db") + "?foreign_keys=true");
	}

	@BeforeEach
	void startWithNoStoredChat() {
		jdbc.update("delete from chat_message");
		when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
	}

	@AfterEach
	void releaseHeldCallsAndWaitForThem() {
		release.countDown();
		inFlight.forEach(request -> request.completeOnTimeout(null, 10, TimeUnit.SECONDS).join());
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void secondMessageWhileTheFirstRunsIsRejected(CapturedOutput output) throws Exception {
		CountDownLatch modelCalled = holdModelCalls("first reply");
		CompletableFuture<HttpResponse<String>> first = postAsync(TestPlayer.USERNAME, "first");
		await(modelCalled);

		assertBusy(post(TestPlayer.USERNAME, "second"));

		release.countDown();
		assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
		verify(chatModel, times(1)).call(any(Prompt.class));
		assertThat(output.getOut().lines().filter(line -> line.contains("Chat message from player"))).hasSize(1);
	}

	@Test
	void aMessageHoldsNoDatabaseConnectionDuringTheModelCall() throws Exception {
		CountDownLatch modelCalled = holdModelCalls("first reply");
		CompletableFuture<HttpResponse<String>> first = postAsync(TestPlayer.USERNAME, "first");
		await(modelCalled);

		assertThat(dataSource.getHikariPoolMXBean().getActiveConnections()).isZero();

		release.countDown();
		assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
	}

	@Test
	void clearingWhileAMessageRunsIsRejectedAndTheExchangeIsStored() throws Exception {
		CountDownLatch modelCalled = holdModelCalls("first reply");
		CompletableFuture<HttpResponse<String>> first = postAsync(TestPlayer.USERNAME, "first");
		await(modelCalled);

		assertBusy(delete(TestPlayer.USERNAME));

		release.countDown();
		assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
		assertThat(storedTexts(TestPlayer.USERNAME)).containsExactly("first", "first reply");
	}

	@Test
	void messageWhileClearingIsRejected() throws Exception {
		CountDownLatch clearing = new CountDownLatch(1);
		doAnswer(invocation -> {
			clearing.countDown();
			release.await(10, TimeUnit.SECONDS);
			return invocation.callRealMethod();
		}).when(chatHistory).forget(anyString());
		CompletableFuture<HttpResponse<String>> clear = deleteAsync(TestPlayer.USERNAME);
		await(clearing);

		assertBusy(post(TestPlayer.USERNAME, "hi"));

		release.countDown();
		assertThat(clear.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
		verify(chatModel, never()).call(any(Prompt.class));
	}

	@Test
	void rejectedRequestLeavesTheRunningOneLocked() throws Exception {
		CountDownLatch modelCalled = holdModelCalls("first reply");
		CompletableFuture<HttpResponse<String>> first = postAsync(TestPlayer.USERNAME, "first");
		await(modelCalled);
		assertBusy(post(TestPlayer.USERNAME, "second"));

		assertBusy(post(TestPlayer.USERNAME, "third"));

		release.countDown();
		assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
		verify(chatModel, times(1)).call(any(Prompt.class));
	}

	/** reason: guard; a lock shared by all users would reject the second user. */
	@Test
	void twoUsersCanChatAtOnce() throws Exception {
		CountDownLatch bothCalled = new CountDownLatch(2);
		when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
			bothCalled.countDown();
			bothCalled.await(5, TimeUnit.SECONDS);
			return response("hello");
		});

		CompletableFuture<HttpResponse<String>> player = postAsync(TestPlayer.USERNAME, "hi");
		CompletableFuture<HttpResponse<String>> other = postAsync(TestPlayer.OTHER_USERNAME, "hi");

		assertThat(player.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
		assertThat(other.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
		assertThat(bothCalled.getCount()).as("both model calls ran at once").isZero();
	}

	/** reason: guard; a lock not released in finally would block the next message. */
	@Test
	void historyReadFailureReleasesTheLock() throws Exception {
		doThrow(new DataAccessResourceFailureException("database is locked")).doCallRealMethod()
				.when(chatHistory).historyOf(anyString());
		when(chatModel.call(any(Prompt.class))).thenReturn(response("hello"));

		assertThat(post(TestPlayer.USERNAME, "hi").statusCode()).isEqualTo(500);

		assertThat(post(TestPlayer.USERNAME, "hi again").statusCode()).isEqualTo(200);
	}

	/** reason: guard; a lock not released in finally would block the next message. */
	@Test
	void modelFailureReleasesTheLock() throws Exception {
		when(chatModel.call(any(Prompt.class)))
				.thenThrow(new RuntimeException("Failed to generate content"))
				.thenReturn(response("hello"));

		assertThat(post(TestPlayer.USERNAME, "hi").statusCode()).isEqualTo(502);

		assertThat(post(TestPlayer.USERNAME, "hi again").statusCode()).isEqualTo(200);
	}

	/** reason: guard; a lock not released in finally would block the next message. */
	@Test
	void toolFailureReleasesTheLock() throws Exception {
		when(generator.generate("fire", "water", List.of())).thenThrow(new IllegalStateException("unexpected"));
		when(chatModel.call(any(Prompt.class)))
				.thenReturn(new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("")
						.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "combine",
								"{\"a\":\"fire\",\"b\":\"water\"}")))
						.build()))))
				.thenReturn(response("hello"));

		assertThat(post(TestPlayer.USERNAME, "combine fire and water").statusCode()).isEqualTo(500);

		assertThat(post(TestPlayer.USERNAME, "hi again").statusCode()).isEqualTo(200);
	}

	/** reason: guard; the lock must be released and the failure logged. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void saveFailureReleasesTheLockAndIsLoggedAsFailed(CapturedOutput output) throws Exception {
		doThrow(new DataAccessResourceFailureException("database is locked")).doCallRealMethod()
				.when(chatHistory).remember(anyString(), anyString(), anyString());
		when(chatModel.call(any(Prompt.class))).thenReturn(response("hello"));

		assertThat(post(TestPlayer.USERNAME, "hi").statusCode()).isEqualTo(500);
		assertThat(output.getOut()).contains("outcome=failed");

		assertThat(post(TestPlayer.USERNAME, "hi again").statusCode()).isEqualTo(200);
	}

	/** reason: guard; a lock not released in finally would block the next message. */
	@Test
	void clearFailureReleasesTheLock() throws Exception {
		doThrow(new DataAccessResourceFailureException("database is locked")).doCallRealMethod()
				.when(chatHistory).forget(anyString());
		when(chatModel.call(any(Prompt.class))).thenReturn(response("hello"));

		assertThat(delete(TestPlayer.USERNAME).statusCode()).isEqualTo(500);

		assertThat(post(TestPlayer.USERNAME, "hi").statusCode()).isEqualTo(200);
	}

	/** Holds every model call until {@link #release}; the latch opens when the first call arrives. */
	private CountDownLatch holdModelCalls(String reply) {
		CountDownLatch called = new CountDownLatch(1);
		when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
			called.countDown();
			release.await(10, TimeUnit.SECONDS);
			return response(reply);
		});
		return called;
	}

	private static void await(CountDownLatch latch) throws InterruptedException {
		assertThat(latch.await(10, TimeUnit.SECONDS)).as("the held call started").isTrue();
	}

	private static void assertBusy(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(409);
		assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		assertThat(new JsonContent(response.body())).extractingPath("$.detail").isEqualTo(BUSY);
	}

	private List<String> storedTexts(String username) {
		return storedMessages.findByUser_IdOrderByIdAsc(users.idOf(username)).stream()
				.map(ChatMessage::getContent).toList();
	}

	private HttpResponse<String> post(String username, String message) throws Exception {
		return postAsync(username, message).get(10, TimeUnit.SECONDS);
	}

	private CompletableFuture<HttpResponse<String>> postAsync(String username, String message) {
		return send(request(username).header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
				.POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"" + message + "\"}")));
	}

	private HttpResponse<String> delete(String username) throws Exception {
		return deleteAsync(username).get(10, TimeUnit.SECONDS);
	}

	private CompletableFuture<HttpResponse<String>> deleteAsync(String username) {
		return send(request(username).DELETE());
	}

	private HttpRequest.Builder request(String username) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat"))
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(username));
	}

	private CompletableFuture<HttpResponse<String>> send(HttpRequest.Builder request) {
		CompletableFuture<HttpResponse<String>> response = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
		inFlight.add(response);
		return response;
	}

	private static ChatResponse response(String text) {
		return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
	}

}

package fullclanker.alchemist.application;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.ChatEvent;
import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import fullclanker.alchemist.domain.port.out.ChatAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.reactivestreams.Subscription;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import reactor.core.Disposable;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link SendChatMessage#stream} cancelled by its subscriber, on a file database without a test transaction. */
@SpringBootTest
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatServiceStreamTest {

	@TempDir
	static Path temporaryDirectory;

	private static final CombineResult STEAM =
			new CombineResult(new ItemDto(5L, "Steam", "💨", null, List.of("gas", "hot"), TestPlayer.USERNAME), true, true);

	private static final long SLOW_HISTORY_READ_MILLIS = 60;

	@Autowired
	private SendChatMessage sendChat;

	@Autowired
	private FindChatHistory findHistory;

	@Autowired
	private JdbcTemplate jdbc;

	@MockitoBean
	private ChatAssistant assistant;

	@MockitoSpyBean
	private ChatHistoryService chatHistory;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("chat-service-stream.db") + "?foreign_keys=true");
	}

	@BeforeEach
	void startWithNoStoredChat() {
		jdbc.update("delete from chat_message");
	}

	@Test
	void toolEventsKeepTheirPlaceBetweenTokensWhenRequestedOneAtATime() {
		streamsAToolStep(turn -> {
			turn.tryCountToolCall();
			turn.status("combining fire + water");
			turn.addCombined(STEAM);
		});
		List<ChatEvent> received = new CopyOnWriteArrayList<>();

		sendChat.stream(TestPlayer.USERNAME, "combine fire and water", Tone.FRIENDLY).subscribe(new BaseSubscriber<>() {
			@Override
			protected void hookOnSubscribe(Subscription subscription) {
				request(1);
			}

			@Override
			protected void hookOnNext(ChatEvent event) {
				received.add(event);
				request(1);
			}
		});

		assertThat(received).containsExactly(new ChatEvent.Token("Let me combine those."),
				new ChatEvent.Status("combining fire + water"), new ChatEvent.Combined(STEAM),
				new ChatEvent.Token("You made Steam!"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("toolSteps")
	void savedReplyLeavesOutTheToolStepText(String step, Consumer<ChatTurn> toolCall) {
		streamsAToolStep(toolCall);

		sendChat.stream(TestPlayer.USERNAME, "combine fire and water", Tone.FRIENDLY).blockLast();

		assertThat(findHistory.historyOf(TestPlayer.USERNAME)).extracting(ChatEntry::content)
				.containsExactly("combine fire and water", "You made Steam!");
	}

	static Stream<Arguments> toolSteps() {
		return Stream.of(
				Arguments.of("an accepted call", (Consumer<ChatTurn>) turn -> {
					turn.tryCountToolCall();
					turn.status("combining fire + water");
				}),
				Arguments.of("a call past the call limit", (Consumer<ChatTurn>) ChatTurn::countRefusedToolCall),
				Arguments.of("a call refused for the combine limit or bad input", (Consumer<ChatTurn>) ChatTurn::tryCountToolCall));
	}

	/** The model writes a tool step's text, makes the tool call, then writes its reply. */
	private void streamsAToolStep(Consumer<ChatTurn> toolCall) {
		when(assistant.stream(any(), anyString(), any(), any())).thenAnswer(invocation -> {
			ChatTurn turn = invocation.getArgument(3);
			return Flux.<String>create(sink -> {
				sink.next("Let me combine those.");
				toolCall.accept(turn);
				sink.next("You made Steam!");
				sink.complete();
			});
		});
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void eachSubscriptionIsAWholeMessage(CapturedOutput output) {
		when(assistant.stream(any(), anyString(), any(), any())).thenAnswer(invocation -> Flux.just("Hello!"));
		Flux<ChatEvent> stream = sendChat.stream(TestPlayer.USERNAME, "hi", Tone.FRIENDLY);

		stream.blockLast(Duration.ofSeconds(5));
		stream.blockLast(Duration.ofSeconds(5));

		assertThat(findHistory.historyOf(TestPlayer.USERNAME)).extracting(ChatEntry::content)
				.containsExactly("hi", "Hello!", "hi", "Hello!");
		assertThat(output.getOut().lines().filter(line -> line.contains("outcome=ok"))).hasSize(2);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void streamedDurationIncludesTheHistoryRead(CapturedOutput output) {
		doAnswer(invocation -> {
			Thread.sleep(SLOW_HISTORY_READ_MILLIS);
			return invocation.callRealMethod();
		}).when(chatHistory).historyOf(TestPlayer.USERNAME);
		when(assistant.stream(any(), anyString(), any(), any())).thenReturn(Flux.just("Hello!"));

		sendChat.stream(TestPlayer.USERNAME, "hi", Tone.FRIENDLY).blockLast(Duration.ofSeconds(5));

		assertThat(loggedDuration(output, "ok")).isGreaterThanOrEqualTo(SLOW_HISTORY_READ_MILLIS);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void failedHistoryReadLogsTheTimeItTook(CapturedOutput output) {
		doAnswer(invocation -> {
			Thread.sleep(SLOW_HISTORY_READ_MILLIS);
			throw new IllegalStateException("database down");
		}).when(chatHistory).historyOf(TestPlayer.USERNAME);

		assertThatThrownBy(() -> sendChat.stream(TestPlayer.USERNAME, "hi", Tone.FRIENDLY))
				.isInstanceOf(IllegalStateException.class);

		assertThat(loggedDuration(output, "failed")).isGreaterThanOrEqualTo(SLOW_HISTORY_READ_MILLIS);
	}

	/** The duration in the streamed message's log line. */
	private static long loggedDuration(CapturedOutput output, String outcome) {
		Matcher matcher = Pattern.compile("outcome=" + outcome + ", duration=(\\d+) ms, streamed=true\\)")
				.matcher(output.getOut());
		assertThat(matcher.find()).isTrue();
		return Long.parseLong(matcher.group(1));
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void cancelStopsTheModelStreamAndStoresNothing(CapturedOutput output) {
		Sinks.Many<String> model = Sinks.many().unicast().onBackpressureBuffer();
		AtomicBoolean modelCancelled = new AtomicBoolean();
		when(assistant.stream(any(), anyString(), any(), any()))
				.thenReturn(model.asFlux().doOnCancel(() -> modelCancelled.set(true)));
		List<ChatEvent> received = new CopyOnWriteArrayList<>();
		Disposable subscription = sendChat.stream(TestPlayer.USERNAME, "hi", Tone.FRIENDLY).subscribe(received::add);
		model.tryEmitNext("Hello");

		subscription.dispose();
		model.tryEmitNext(", alchemist!");
		model.tryEmitComplete();

		assertThat(received).containsExactly(new ChatEvent.Token("Hello"));
		assertThat(modelCancelled).isTrue();
		verify(chatHistory, never()).remember(anyString(), anyString(), anyString());
		assertThat(output.getOut()).containsPattern("outcome=cancelled, duration=\\d+ ms, streamed=true\\)");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void cancelRacingTheEndLogsOnceAndStoresOnlyWhenOk(CapturedOutput output) throws Exception {
		int rounds = 30;
		for (int round = 0; round < rounds; round++) {
			Sinks.Many<String> model = Sinks.many().unicast().onBackpressureBuffer();
			when(assistant.stream(any(), eq("race " + round), any(), any())).thenReturn(model.asFlux());
			Disposable subscription = sendChat.stream(TestPlayer.USERNAME, "race " + round, Tone.FRIENDLY).subscribe();
			model.tryEmitNext("Hello!");
			CountDownLatch start = new CountDownLatch(1);
			Thread end = Thread.ofPlatform().start(() -> {
				await(start);
				model.tryEmitComplete();
			});
			Thread cancel = Thread.ofPlatform().start(() -> {
				await(start);
				subscription.dispose();
			});

			start.countDown();
			end.join(10_000);
			cancel.join(10_000);
		}

		List<String> lines = output.getOut().lines().filter(line -> line.contains("Chat message from player")).toList();
		assertThat(lines).hasSize(rounds);
		long saves = mockingDetails(chatHistory).getInvocations().stream()
				.filter(invocation -> invocation.getMethod().getName().equals("remember")).count();
		assertThat(lines.stream().filter(line -> line.contains("outcome=ok")).count()).isEqualTo(saves);
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

}

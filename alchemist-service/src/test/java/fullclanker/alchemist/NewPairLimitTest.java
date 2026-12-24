package fullclanker.alchemist;

import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.exception.AiServiceUnavailableException;
import fullclanker.alchemist.domain.exception.ItemGenerationException;
import fullclanker.alchemist.domain.exception.NewPairLimitException;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.ConnectException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The daily cap on new pairs, set to 3; each test plays on its own two days. */
@SpringBootTest(properties = "combine.max-new-pairs-per-day=3")
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class NewPairLimitTest {

	private static final String PLAYER = TestPlayer.USERNAME;
	private static final String LIMIT_REACHED = "You've used today's 3 new combinations. "
			+ "Known pairs still work; the count resets at midnight UTC.";
	private static final GeneratedItem STEAM = new GeneratedItem("Steam", "💨", List.of("gas"));

	private static Instant noon = Instant.parse("2026-12-24T12:00:00Z");

	@TempDir
	static Path temporaryDirectory;

	@Autowired
	private CombineItems combine;

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private ItemGenerator generator;

	@MockitoBean
	private ItemSearch itemSearch;

	@MockitoBean
	private ChatModel chatModel;

	@MockitoBean
	private Clock clock;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("limit.db") + "?foreign_keys=true");
	}

	@BeforeEach
	void startOnUnusedDays() {
		noon = noon.plus(Duration.ofDays(2));
		when(clock.instant()).thenReturn(noon);
		when(generator.generate(any(), any(), any())).thenReturn(STEAM);
	}

	@Test
	void aNewPairPastTheLimitIsRefusedOverRest() {
		useUpTheLimit(PLAYER);

		assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"water","b":"earth"}
						"""))
				.hasStatus(429)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
				.bodyJson()
				.extractingPath("$.detail").isEqualTo(LIMIT_REACHED);
	}

	@Test
	void inChatTheModelGetsTheRefusalAndTheMessageStillSucceeds() {
		useUpTheLimit(PLAYER);
		AssistantMessage combineCall = AssistantMessage.builder().content("")
				.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "combine",
						"{\"a\":\"water\",\"b\":\"earth\"}")))
				.build();
		when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
		when(chatModel.call(any(Prompt.class))).thenReturn(modelReply(combineCall),
				modelReply(new AssistantMessage("No more new pairs today.")));

		var body = assertThat(mvc.post().uri("/chat")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"message":"combine water and earth"}
						"""))
				.hasStatusOk()
				.bodyJson();

		body.extractingPath("$.reply").isEqualTo("No more new pairs today.");
		body.extractingPath("$.combined").asArray().isEmpty();
		ArgumentCaptor<Prompt> prompts = ArgumentCaptor.captor();
		verify(chatModel, times(2)).call(prompts.capture());
		assertThat(prompts.getValue().getInstructions().getLast())
				.isInstanceOfSatisfying(ToolResponseMessage.class, message -> assertThat(message.getResponses())
						.singleElement()
						.extracting(ToolResponseMessage.ToolResponse::responseData)
						.isEqualTo("{\"error\":\"" + LIMIT_REACHED + "\"}"));
	}

	@Test
	void aRefusedPairCallsNeitherTheAiNorTheSearchAndLogsOneWarning(CapturedOutput output) {
		useUpTheLimit(PLAYER);
		clearInvocations(generator, itemSearch);

		assertRefused(PLAYER);

		verifyNoInteractions(generator, itemSearch);
		assertThat(output.getAll().lines().filter(line -> line.contains("WARN") && line.contains("CombineService")))
				.singleElement().asString().endsWith("New pair refused for player: today's limit of 3 is reached");
	}

	@Test
	void eachUserHasTheirOwnCount() {
		useUpTheLimit(PLAYER);

		assertThatCode(() -> combine.combine(TestPlayer.OTHER_USERNAME, "water", "earth")).doesNotThrowAnyException();
	}

	@Test
	void knownPairsNeverCountAndStillWorkPastTheLimit() {
		combine.combine(PLAYER, "fire", "water");
		for (int i = 0; i < 5; i++) {
			combine.combine(PLAYER, "water", "fire");
		}
		combine.combine(PLAYER, "fire", "earth");
		combine.combine(PLAYER, "fire", "air");
		assertRefused(PLAYER);

		assertThat(combine.combine(PLAYER, "fire", "water").item().name()).isEqualTo("Steam");
	}

	@Test
	void aBadAiAnswerCounts() {
		when(generator.generate(any(), any(), any())).thenThrow(new ItemGenerationException("AI call failed"));
		for (int i = 0; i < 3; i++) {
			assertThatThrownBy(() -> combine.combine(PLAYER, "water", "earth")).isInstanceOf(ItemGenerationException.class);
		}

		assertRefused(PLAYER);
	}

	@Test
	void aPairIsGivenBackWhenAiServiceIsDown() {
		doThrow(aiServiceDown()).when(generator).generate(any(), any(), any());
		for (int i = 0; i < 5; i++) {
			assertThatThrownBy(() -> combine.combine(PLAYER, "water", "earth"))
					.isInstanceOf(AiServiceUnavailableException.class);
		}
		doReturn(STEAM).when(generator).generate(any(), any(), any());

		useUpTheLimit(PLAYER);

		assertRefused(PLAYER);
	}

	@Test
	void givingBackAfterMidnightLeavesTheNewDaysCountAlone() {
		when(generator.generate("water", "earth", List.of())).thenAnswer(call -> {
			when(clock.instant()).thenReturn(noon.plus(Duration.ofHours(12)));
			combine.combine(PLAYER, "fire", "water");
			throw aiServiceDown();
		});
		assertThatThrownBy(() -> combine.combine(PLAYER, "water", "earth"))
				.isInstanceOf(AiServiceUnavailableException.class);

		combine.combine(PLAYER, "fire", "earth");
		combine.combine(PLAYER, "fire", "air");

		assertRefused(PLAYER);
	}

	@Test
	void theCountStartsAgainAtMidnightUtc() {
		useUpTheLimit(PLAYER);
		when(clock.instant()).thenReturn(noon.plus(Duration.ofHours(12)).minusMillis(1));
		assertRefused(PLAYER);

		when(clock.instant()).thenReturn(noon.plus(Duration.ofHours(12)));

		assertThatCode(() -> combine.combine(PLAYER, "water", "earth")).doesNotThrowAnyException();
	}

	/** Every AI answer is bad, so the pair stays new; the threads spin at the clock until all are there, or 20 ms. */
	@RepeatedTest(10)
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	void parallelNewPairsNeverPassTheLimit() throws Exception {
		when(generator.generate(any(), any(), any())).thenThrow(new ItemGenerationException("AI call failed"));
		CountDownLatch missing = new CountDownLatch(8);
		doAnswer(call -> {
			missing.countDown();
			long end = System.nanoTime() + MILLISECONDS.toNanos(20);
			while (missing.getCount() > 0 && System.nanoTime() < end) {
				Thread.onSpinWait();
			}
			return noon;
		}).when(clock).instant();
		Callable<Throwable> newPair = () -> catchThrowable(() -> combine.combine(PLAYER, "water", "earth"));

		List<Throwable> failures = new ArrayList<>();
		try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
			for (Future<Throwable> failure : threads.invokeAll(Collections.nCopies(8, newPair))) {
				failures.add(failure.get());
			}
		}

		assertThat(failures).filteredOn(ItemGenerationException.class::isInstance).hasSize(3);
		assertThat(failures).filteredOn(NewPairLimitException.class::isInstance).hasSize(5);
	}

	private void useUpTheLimit(String username) {
		combine.combine(username, "fire", "water");
		combine.combine(username, "fire", "earth");
		combine.combine(username, "fire", "air");
	}

	private void assertRefused(String username) {
		assertThatThrownBy(() -> combine.combine(username, "earth", "air"))
				.isInstanceOf(NewPairLimitException.class)
				.hasMessage(LIMIT_REACHED);
	}

	private static ChatResponse modelReply(AssistantMessage message) {
		return new ChatResponse(List.of(new Generation(message)));
	}

	private static AiServiceUnavailableException aiServiceDown() {
		return new AiServiceUnavailableException("AI service is unavailable", new ConnectException());
	}

}

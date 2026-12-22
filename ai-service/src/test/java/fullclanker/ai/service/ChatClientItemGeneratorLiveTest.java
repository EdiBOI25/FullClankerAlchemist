package fullclanker.ai.service;

import fullclanker.ai.dto.GeneratedItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.evaluation.RelevancyEvaluator;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.evaluation.EvaluationRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
		"spring.ai.model.chat=${AI_PROVIDER:google-genai}",
		"spring.ai.google.genai.api-key=${GEMINI_API_KEY:}"})
@EnabledIf("liveTestsEnabled")
class ChatClientItemGeneratorLiveTest {

	private static final String GAME_RULE = """
			This is an alchemy game: combining items makes a new one, which may be real, fantasy or sci-fi. \
			A result is in line with the rules if it has a recognisable link, even a loose one, to %s.""";

	@Autowired
	private ChatClientItemGenerator generator;

	@Autowired
	private ChatModel model;

	// Shortcut: fixed pause for Gemini's free tier (15 requests a minute); drop it on a paid key
	@BeforeEach
	void pauseOnGemini(@Value("${spring.ai.model.chat}") String provider) throws InterruptedException {
		if (provider.equals("google-genai")) {
			Thread.sleep(Duration.ofSeconds(8));
		}
	}

	@Test
	void realModelReturnsNameTagsAndEmoji() {
		GeneratedItem item = generator.generate("fire", "water", List.of());

		assertThat(item.name()).isNotBlank();
		assertThat(item.tags()).isNotEmpty();
		assertThat(item.emoji()).isNotBlank();
	}

	@ParameterizedTest
	@CsvSource({"fire, water", "earth, earth", "Dragon, Library"})
	void generatedItemFitsThePair(String a, String b) {
		GeneratedItem item = generator.generate(a, b, List.of());

		assertThat(fitsThePair(a, b, item)).as("%s + %s fits: %s", a, b, item).isTrue();
	}

	@Test
	void similarItemThatIsClearlyTheResultIsReused() {
		assertThat(generator.generate("fire", "water", List.of()).name()).as("Name without similar items").isNotEqualTo("Water Vapor");

		assertThat(generator.generate("fire", "water", List.of("Water Vapor")).name()).as("Name with similar items").isEqualTo("Water Vapor");
	}

	@Test
	void unrelatedSimilarItemsAreNotReused() {
		assertThat(generator.generate("fire", "water", List.of("Dragon", "Castle")).name()).isNotIn("Dragon", "Castle");
	}

	@Test
	void judgeRejectsAnItemUnrelatedToThePair() {
		assertThat(fitsThePair("fire", "water", new GeneratedItem("Tax Return", "🧾", List.of("paper", "office")))).isFalse();
	}

	@Test
	void judgeRejectsAnItemThatFitsOnlyOneOfThePair() {
		assertThat(fitsThePair("Dragon", "Library", new GeneratedItem("Dragon Egg", "🥚", List.of("creature")))).isFalse();
	}

	/** Whether the judge links the item to the pair. */
	private boolean fitsThePair(String a, String b, GeneratedItem item) {
		String inputs = a.equals(b) ? a : "both %s and %s, not only one of them".formatted(a, b);
		return new RelevancyEvaluator(judge()).evaluate(new EvaluationRequest(
				"What do I get if I combine %s and %s?".formatted(a, b),
				List.of(new Document(GAME_RULE.formatted(inputs))),
				"%s %s, tags: %s".formatted(item.name(), item.emoji(), String.join(", ", item.tags())))).isPass();
	}

	/** The configured model as a one-word judge. */
	private ChatClient.Builder judge() {
		return ChatClient.builder(new ChatModel() {

			/** Keeps only the answer, which must be a bare yes or no. */
			@Override
			public ChatResponse call(Prompt prompt) {
				List<Generation> answer = model.call(prompt).getResults().stream()
						.filter(generation -> StringUtils.hasText(generation.getOutput().getText())).toList();
				assertThat(answer).as("Judge's answer").singleElement()
						.extracting(generation -> generation.getOutput().getText()).asString().matches("(?i)\\s*(yes|no)\\s*");
				return new ChatResponse(answer);
			}

			@Override
			public ChatOptions getOptions() {
				return model.getOptions();
			}

		}).defaultSystem("Answer with exactly one word: YES or NO.");
	}

	/** True when LIVE_TESTS=true and the selected provider's key is set. */
	static boolean liveTestsEnabled() throws IOException {
		Properties dotEnv = new Properties();
		Path file = Files.exists(Path.of(".env")) ? Path.of(".env") : Path.of("../.env");
		if (Files.exists(file)) {
			try (Reader reader = Files.newBufferedReader(file)) {
				dotEnv.load(reader);
			}
		}
		Function<String, String> env = name -> System.getenv().getOrDefault(name, dotEnv.getProperty(name));
		String key = "anthropic".equals(env.apply("AI_PROVIDER")) ? "ANTHROPIC_API_KEY" : "GEMINI_API_KEY";
		return "true".equalsIgnoreCase(env.apply("LIVE_TESTS")) && StringUtils.hasText(env.apply(key));
	}

}

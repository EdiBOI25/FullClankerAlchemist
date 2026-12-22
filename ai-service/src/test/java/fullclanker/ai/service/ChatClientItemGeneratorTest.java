package fullclanker.ai.service;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import fullclanker.ai.dto.GeneratedItem;
import fullclanker.ai.exception.ItemGenerationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ChatClientItemGeneratorTest {

	private static final String OFFER = "Existing items: Water Vapor, Hot Spring. "
			+ "If one of them is clearly the result, answer with its exact name; otherwise invent a new item.";

	private final ChatModel model = mock(ChatModel.class);
	private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
	private final ChatClientItemGenerator generator = new ChatClientItemGenerator(ChatClient.builder(model), validator);

	@Test
	void mapsTheAiResponse(CapturedOutput output) {
		reply("""
				{"name": "Steam", "emoji": "💨", "tags": ["gas", "hot"]}
				""");

		GeneratedItem item = generator.generate("fire", "water", List.of());

		assertThat(item).isEqualTo(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));
		assertThat(output).contains("INFO", "Generated item for fire + water -> Steam (duration=");
	}

	@Test
	void systemPromptHoldsTheRulesAndUserPromptHoldsTheItems() {
		reply("""
				{"name": "Steam", "emoji": "💨", "tags": ["gas"]}
				""");

		generator.generate("fire", "water", List.of());

		ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
		verify(model).call(prompt.capture());
		assertThat(prompt.getValue().getSystemMessage().getText()).contains("fantasy", "sci-fi");
		assertThat(prompt.getValue().getUserMessage().getText()).contains("fire", "water");
	}

	@Test
	void userPromptOffersTheSimilarItems() {
		reply(item("Water Vapor", "💨", quoted("gas")));

		generator.generate("fire", "water", List.of("Water Vapor", "Hot Spring"));

		ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
		verify(model).call(prompt.capture());
		assertThat(prompt.getValue().getUserMessage().getText()).contains("Combine fire + water.", OFFER);
	}

	@Test
	void userPromptWithoutSimilarItemsIsOnlyThePair() {
		reply(item("Steam", "💨", quoted("gas")));

		generator.generate("fire", "water", List.of());

		ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
		verify(model).call(prompt.capture());
		String text = prompt.getValue().getUserMessage().getText();
		assertThat(text.lines()).startsWith("Combine fire + water.", "");
		assertThat(text).doesNotContain("Existing items");
	}

	@Test
	void retryStillOffersTheSimilarItems() {
		reply(item(" ", "💨", quoted("gas")), item("Water Vapor", "💨", quoted("gas")));

		generator.generate("fire", "water", List.of("Water Vapor", "Hot Spring"));

		ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
		verify(model, times(2)).call(prompt.capture());
		assertThat(prompt.getAllValues())
				.allSatisfy(sent -> assertThat(sent.getUserMessage().getText()).contains("Combine fire + water.", OFFER));
	}

	@Test
	void systemPromptAsksForEnglishNameAndTags() {
		reply("""
				{"name": "Steam", "emoji": "💨", "tags": ["gas"]}
				""");

		generator.generate("fire", "water", List.of());

		ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
		verify(model).call(prompt.capture());
		assertThat(prompt.getValue().getSystemMessage().getText()).contains("name in English", "tags in English");
	}

	@Test
	void systemPromptAsksForTheEnglishAlphabetOnly() {
		reply("""
				{"name": "Steam", "emoji": "💨", "tags": ["gas"]}
				""");

		generator.generate("fire", "water", List.of());

		ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
		verify(model).call(prompt.capture());
		assertThat(prompt.getValue().getSystemMessage().getText())
				.contains("English alphabet only", "no accents", "ß as ss", "æ as ae", "œ as oe");
	}

	@Test
	void systemPromptAsksForLatinLettersForOtherAlphabets() {
		reply("""
				{"name": "Steam", "emoji": "💨", "tags": ["gas"]}
				""");

		generator.generate("fire", "water", List.of());

		ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
		verify(model).call(prompt.capture());
		assertThat(prompt.getValue().getSystemMessage().getText()).contains("Latin letters", "usual English name", "Moscow, not Moskva");
	}

	@ParameterizedTest(name = "{2} -> {3}")
	@MethodSource("accentedNames")
	void accentedNameIsFoldedToAscii(String a, String b, String name, String folded, String emoji, String tag) {
		reply(item(name, emoji, quoted(tag)));

		GeneratedItem item = generator.generate(a, b, List.of());

		assertThat(item).isEqualTo(new GeneratedItem(folded, emoji, List.of(tag)));
	}

	@ParameterizedTest(name = "{2} -> {3}")
	@MethodSource("punctuatedNames")
	void typographicPunctuationAndSpacesAreFoldedToAscii(String a, String b, String name, String folded, String emoji, String tag) {
		reply(item(name, emoji, quoted(tag)));

		GeneratedItem item = generator.generate(a, b, List.of());

		assertThat(item).isEqualTo(new GeneratedItem(folded, emoji, List.of(tag)));
	}

	@Test
	void accentedTagIsFolded() {
		reply(item("Latte", "☕", quoted("café", "drink")));

		GeneratedItem item = generator.generate("coffee", "milk", List.of());

		assertThat(item.tags()).containsExactly("cafe", "drink");
	}

	@Test
	void nonLatinNameIsRetriedOnceThenFails() {
		reply(item("Москва", "🏙️", quoted("city")), item("Москва", "🏙️", quoted("city")));

		assertThatThrownBy(() -> generator.generate("city", "snow", List.of()))
				.isInstanceOf(ItemGenerationException.class)
				.hasMessageContaining("invalid item")
				.satisfies(second -> {
					assertThat(second.getCause()).hasMessageContaining("name");
					assertThat(second.getSuppressed())
							.singleElement()
							.satisfies(first -> assertThat(first.getCause()).hasMessageContaining("name"));
				});
		verify(model, times(2)).call(any(Prompt.class));
	}

	@Test
	void providerFailureBecomesItemGenerationException() {
		RuntimeException failure = new RuntimeException("503 from provider");
		when(model.getOptions()).thenReturn(ChatOptions.builder().build());
		when(model.call(any(Prompt.class))).thenThrow(failure);

		assertThatThrownBy(() -> generator.generate("fire", "water", List.of()))
				.isInstanceOf(ItemGenerationException.class)
				.hasCause(failure);
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "not json", "null"})
	void unusableReplyBecomesItemGenerationException(String reply) {
		reply(reply);

		assertThatThrownBy(() -> generator.generate("fire", "water", List.of()))
				.isInstanceOf(ItemGenerationException.class);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidItems")
	void invalidItemBecomesItemGenerationException(String rule, String json, String property) {
		reply(json);

		assertThatThrownBy(() -> generator.generate("fire", "water", List.of()))
				.isInstanceOf(ItemGenerationException.class)
				.hasMessageContaining("invalid item")
				.cause()
				.isInstanceOf(ConstraintViolationException.class)
				.hasMessageContaining(property);
	}

	@Test
	void itemAtTheLimitsIsAccepted() {
		String tag = "a".repeat(30);
		reply(item("a".repeat(50), "💨".repeat(8), quoted(tag, tag, tag, tag, tag)));

		GeneratedItem item = generator.generate("fire", "water", List.of());

		assertThat(item.name()).hasSize(50);
		assertThat(item.emoji()).hasSize(16);
		assertThat(item.tags()).hasSize(5);
	}

	@Test
	void invalidResultIsRetriedOnce(CapturedOutput output) {
		reply(item(" ", "💨", quoted("gas")), item("Steam", "💨", quoted("gas")));

		GeneratedItem item = generator.generate("fire", "water", List.of());

		assertThat(item.name()).isEqualTo("Steam");
		assertThat(output).contains("WARN", "AI result generation failed for fire + water; retrying");
		verify(model, times(2)).call(any(Prompt.class));
	}

	@Test
	void providerFailureIsRetriedOnce() {
		when(model.getOptions()).thenReturn(ChatOptions.builder().build());
		when(model.call(any(Prompt.class)))
				.thenThrow(new RuntimeException("503 from provider"))
				.thenReturn(response(item("Steam", "💨", quoted("gas"))));

		GeneratedItem item = generator.generate("fire", "water", List.of());

		assertThat(item.name()).isEqualTo("Steam");
		verify(model, times(2)).call(any(Prompt.class));
	}

	@Test
	void secondFailureIsThrownWithTheFirstAttached() {
		reply(item(" ", "💨", quoted("gas")), "not json");

		assertThatThrownBy(() -> generator.generate("fire", "water", List.of()))
				.isInstanceOf(ItemGenerationException.class)
				.hasMessageContaining("AI call failed")
				.satisfies(second -> assertThat(second.getSuppressed())
						.singleElement()
						.satisfies(first -> assertThat(first).hasMessageContaining("invalid item")));
		verify(model, times(2)).call(any(Prompt.class));
	}

	@Test
	void invalidResultTwiceIsThrownWithBothReasons() {
		reply(item(" ", "💨", quoted("gas")), item("Steam", " ", quoted("gas")));

		assertThatThrownBy(() -> generator.generate("fire", "water", List.of()))
				.isInstanceOf(ItemGenerationException.class)
				.hasMessageContaining("invalid item")
				.satisfies(second -> {
					assertThat(second.getCause()).hasMessageContaining("emoji");
					assertThat(second.getSuppressed())
							.singleElement()
							.satisfies(first -> assertThat(first.getCause()).hasMessageContaining("name"));
				});
		verify(model, times(2)).call(any(Prompt.class));
	}

	static Stream<Arguments> invalidItems() {
		return Stream.of(
				Arguments.of("blank name", item(" ", "💨", quoted("gas")), "name"),
				Arguments.of("name over 50 chars", item("a".repeat(51), "💨", quoted("gas")), "name"),
				Arguments.of("blank emoji", item("Steam", " ", quoted("gas")), "emoji"),
				Arguments.of("emoji over 16 chars", item("Steam", "💨".repeat(8) + "a", quoted("gas")), "emoji"),
				Arguments.of("missing tags", """
						{"name": "Steam", "emoji": "💨"}
						""", "tags"),
				Arguments.of("no tags", item("Steam", "💨", ""), "tags"),
				Arguments.of("more than 5 tags", item("Steam", "💨", quoted("a", "b", "c", "d", "e", "f")), "tags"),
				Arguments.of("blank tag", item("Steam", "💨", quoted(" ")), "tags"),
				Arguments.of("tag over 30 chars", item("Steam", "💨", quoted("a".repeat(31))), "tags"),
				Arguments.of("non-Latin name", item("Пар", "💨", quoted("gas")), "name"),
				Arguments.of("non-Latin tag", item("Steam", "💨", quoted("蒸気")), "tags"));
	}

	static Stream<Arguments> accentedNames() {
		return Stream.of(
				Arguments.of("pineapple", "rum", "Piña Colada", "Pina Colada", "🍹", "drink"),
				Arguments.of("cream", "sugar", "Crème Brûlée", "Creme Brulee", "🍮", "dessert"),
				Arguments.of("road", "city", "Straße", "Strasse", "🛣️", "road"),
				Arguments.of("bread", "butter", "Smørrebrød", "Smorrebrod", "🥪", "food"),
				Arguments.of("book", "knowledge", "Encyclopædia", "Encyclopaedia", "📚", "book"),
				Arguments.of("beef", "wine", "Bœuf Bourguignon", "Boeuf Bourguignon", "🍲", "food"),
				Arguments.of("meat", "smoke", "Kiełbasa", "Kielbasa", "🌭", "food"),
				Arguments.of("city", "factory", "Łódź", "Lodz", "🏭", "city"),
				Arguments.of("anise", "grape", "Rakı", "Raki", "🥃", "drink"),
				Arguments.of("corn", "water", "Mămăligă", "Mamaliga", "🌽", "food"),
				Arguments.of("plum", "fire", "Țuică", "Tuica", "🥃", "drink"),
				Arguments.of("oats", "milk", "Müsli", "Musli", "🥣", "food"),
				Arguments.of("thunder", "hammer", "Þór", "Thor", "⚡", "god"),
				Arguments.of("ice", "cream", "Ĳsje", "IJsje", "🍦", "dessert"));
	}

	static Stream<Arguments> punctuatedNames() {
		return Stream.of(
				Arguments.of("dragon", "fire", "Dragon’s Breath", "Dragon's Breath", "🐉", "fire"),
				Arguments.of("pumpkin", "fire", "Jack–o–Lantern", "Jack-o-Lantern", "🎃", "halloween"),
				Arguments.of("stone", "life", "Golem ", "Golem", "🗿", "creature"),
				Arguments.of("ice", "cream", "Ice Cream", "Ice Cream", "🍨", "dessert"),
				Arguments.of("pineapple", "fruit punch", "Hawaiʻi Punch", "Hawai'i Punch", "🍍", "drink"));
	}

	private static String item(String name, String emoji, String tags) {
		return """
				{"name": "%s", "emoji": "%s", "tags": [%s]}
				""".formatted(name, emoji, tags);
	}

	private static String quoted(String... tags) {
		return Stream.of(tags).map(tag -> "\"" + tag + "\"").collect(Collectors.joining(", "));
	}

	private void reply(String... jsons) {
		when(model.getOptions()).thenReturn(ChatOptions.builder().build());
		OngoingStubbing<ChatResponse> call = when(model.call(any(Prompt.class)));
		for (String json : jsons) {
			call = call.thenReturn(response(json));
		}
	}

	private static ChatResponse response(String json) {
		return new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
	}

}

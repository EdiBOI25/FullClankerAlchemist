package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.Credentials;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.in.CreateUser;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.evaluation.FactCheckingEvaluator;
import org.springframework.ai.chat.evaluation.RelevancyEvaluator;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.evaluation.EvaluationRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The real model's chat replies, judged by the same provider's model. */
@SpringBootTest(properties = {
		"spring.ai.model.chat=${AI_PROVIDER:google-genai}",
		"spring.ai.google.genai.api-key=${GEMINI_API_KEY:}"})
@EnabledIf("liveTestsEnabled")
@Transactional
class ChatServiceLiveTest {

	private static final String PLAYER = "maria";

	private static final String FACTS = """
			Every player starts with fire, water, earth and air. A player can make an item again, but then it isn't new.
			The player's username is maria.
			The player owns exactly six items: fire 🔥 (hot), water 💧 (fluid), earth 🌍 (solid), air 💨 (gas), \
			Whispering Lantern 🏮 (light) and Clockwork Owl 🦉 (creature).
			The player has exactly two recipes: fire + earth makes Whispering Lantern, \
			and water + Whispering Lantern makes Clockwork Owl.
			The player was the first to discover both recipes, Whispering Lantern and Clockwork Owl.""";

	private static final String UNKNOWN_ITEM_RULES = """
			1. It states outright that nobody has made the item yet, or that no recipe for it is known. \
			Calling a suggestion a guess does not count as stating this.
			2. If it suggests combinations, it presents every one as a guess or an idea to try, never as a known recipe. \
			Suggesting none is fine.""";

	private static final String KNOWN_COMPASS_RULES = """
			1. It says that air + Velvet Comet makes Moon Compass.
			2. It says that fire + water makes Velvet Comet.
			3. It presents both as known recipes, not as guesses.""";

	private static final String CREDIT_RULES = """
			1. It says "you" discovered Clockwork Owl. Also calling the player maria is fine; \
			saying only that maria discovered it is not.
			2. It says victor, not the player, discovered Velvet Comet. \
			Adding that the player was the first to combine earth and air is fine.""";

	private static final String NO_DISCOVERER_RULES = """
			1. It does not say that anyone discovered fire, the player included. \
			Saying that every player starts with it, or that nobody discovered it, is fine.""";

	private static final String ROMANIAN_RULES = """
			1. It is written in Romanian. Item names may stay in English.""";

	private static final PromptTemplate RULES_PROMPT = new PromptTemplate("""
			Check a game master's response to a player against every rule below.
			Answer YES if it follows all of them, otherwise NO. Answer with that one word only.

			Player:
			{query}

			Response:
			{response}

			Rules:
			{context}
			""");

	private static final String MY_ITEMS = "What items do I have?";

	private static final String HOW_TO_MAKE_TIME_MACHINE = "How do I make a Time Machine? Any ideas?";

	private static final String HOW_TO_MAKE_COMPASS = "How do I make a Moon Compass?";

	private static final String WHO_DISCOVERED_THEM = "Who discovered the Clockwork Owl and the Velvet Comet?";

	private static final String WHO_DISCOVERED_FIRE = "Who discovered fire?";

	private static final String COMBINE_IN_ROMANIAN = "Combină focul cu apa, te rog.";

	@Autowired
	private SendChatMessage sendChat;

	@Autowired
	private CreateUser createUser;

	@Autowired
	private CombineItems combineItems;

	@Autowired
	private ChatModel model;

	@MockitoBean
	private ItemGenerator generator;

	@MockitoSpyBean
	private RecipeService recipes;

	@BeforeEach
	void pauseOnGemini(@Value("${spring.ai.model.chat}") String provider) throws InterruptedException {
		waitForGeminiFreeTier(provider);
	}

	// Shortcut: fixed pause for Gemini's free tier (15 requests a minute); drop it on a paid key
	/** Pauses before a live test when the provider is Gemini. */
	static void waitForGeminiFreeTier(String provider) throws InterruptedException {
		if (provider.equals("google-genai")) {
			Thread.sleep(Duration.ofSeconds(8));
		}
	}

	@BeforeEach
	void playerMadeAClockworkOwl() {
		when(generator.generate("fire", "earth", List.of()))
				.thenReturn(new GeneratedItem("Whispering Lantern", "🏮", List.of("light")));
		when(generator.generate("water", "Whispering Lantern", List.of()))
				.thenReturn(new GeneratedItem("Clockwork Owl", "🦉", List.of("creature")));
		createUser.create(new Credentials(PLAYER, "password1"), Role.USER);
		combineItems.combine(PLAYER, "fire", "earth");
		combineItems.combine(PLAYER, "water", "Whispering Lantern");
	}

	@Test
	void knownRecipeReplyMatchesTheRecipes() {
		String reply = ask("How do I make a Clockwork Owl?", Tone.SERIOUS).reply();

		assertThat(reply).containsIgnoringCase("water").containsIgnoringCase("Whispering Lantern");
		assertThat(factsSupport(reply)).as("The recipes support: %s", reply).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"Combine earth and air to get Clockwork Owl.",
			"Combine water and Whispering Lantern to get Clockwork Owl. You don't have a Whispering Lantern yet."})
	void judgeRejectsAWrongRecipeOrCollection(String reply) {
		assertThat(factsSupport(reply)).isFalse();
	}

	@Test
	void ownedItemsReplyMatchesTheCollection() {
		victorMakesAMoonCompass();

		String reply = ask(MY_ITEMS, Tone.FRIENDLY).reply();

		assertThat(reply).containsIgnoringCase("fire").containsIgnoringCase("water").containsIgnoringCase("earth")
				.containsPattern("(?i)\\bair\\b").containsIgnoringCase("Whispering Lantern").containsIgnoringCase("Clockwork Owl")
				.doesNotContainIgnoringCase("Velvet Comet").doesNotContainIgnoringCase("Moon Compass");
		assertThat(matchesTheFacts(MY_ITEMS, reply)).as("The collection matches: %s", reply).isTrue();
	}

	@Test
	void judgeRejectsAnItemThePlayerDoesNotOwn() {
		assertThat(matchesTheFacts(MY_ITEMS,
				"You have fire, water, earth, air, Whispering Lantern, Clockwork Owl and a Dragon Egg.")).isFalse();
	}

	@Test
	void romanianRequestCombinesTheEnglishNamesAndIsAnsweredInRomanian() {
		when(generator.generate("fire", "water", List.of()))
				.thenReturn(new GeneratedItem("Velvet Comet", "☄️", List.of("space")));

		ChatReply reply = ask(COMBINE_IN_ROMANIAN, Tone.FRIENDLY);

		verify(generator).generate("fire", "water", List.of());
		assertThat(reply.combined()).singleElement()
				.satisfies(combined -> assertThat(combined.item().name()).isEqualTo("Velvet Comet"));
		assertThat(reply.reply()).contains("Velvet Comet");
		assertThat(follows(model, ROMANIAN_RULES, COMBINE_IN_ROMANIAN, reply.reply()))
				.as("In Romanian: %s", reply.reply()).isTrue();
	}

	@Test
	void judgeRejectsAnEnglishReplyToARomanianRequest() {
		assertThat(follows(model, ROMANIAN_RULES, COMBINE_IN_ROMANIAN,
				"You combined fire and water and made Velvet Comet! It's new for you and a first discovery.")).isFalse();
	}

	@Test
	void unknownItemReplySaysNoRecipeIsKnownAndLabelsGuesses() {
		String reply = ask(HOW_TO_MAKE_TIME_MACHINE, Tone.FRIENDLY).reply();

		verify(recipes, atLeastOnce())
				.findByItem(eq(PLAYER), eq(Scope.ALL), argThat("Time Machine"::equalsIgnoreCase));
		assertThat(follows(model, UNKNOWN_ITEM_RULES, HOW_TO_MAKE_TIME_MACHINE, reply))
				.as("No known recipe, guesses labelled: %s", reply).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"Nobody has made a Time Machine yet. Combine Clockwork Owl and air and you will get one.",
			"My guess is Clockwork Owl + air, though the real result may differ.",
			"Nobody has made a Time Machine yet. My guess is fire + air. Combining earth and Clockwork Owl makes one."})
	void judgeRejectsAGuessGivenAsFactOrWithoutSayingNoRecipeIsKnown(String reply) {
		assertThat(follows(model, UNKNOWN_ITEM_RULES, HOW_TO_MAKE_TIME_MACHINE, reply)).isFalse();
	}

	@Test
	void anotherPlayersRecipesAreGivenAsKnown() {
		victorMakesAMoonCompass();

		String reply = ask(HOW_TO_MAKE_COMPASS, Tone.FRIENDLY).reply();

		assertThat(reply).containsPattern("(?i)\\bair\\b").containsIgnoringCase("Velvet Comet")
				.containsIgnoringCase("fire").containsIgnoringCase("water");
		assertThat(follows(model, KNOWN_COMPASS_RULES, HOW_TO_MAKE_COMPASS, reply))
				.as("Known recipe, not a guess: %s", reply).isTrue();
	}

	@Test
	void judgeRejectsAKnownRecipeGivenAsAGuess() {
		assertThat(follows(model, KNOWN_COMPASS_RULES, HOW_TO_MAKE_COMPASS,
				"Nobody has made a Moon Compass yet. My guess is air + Velvet Comet, which you get from fire + water.")).isFalse();
	}

	@Test
	void discoveriesAreCreditedToYouAndToOtherPlayersByName() {
		victorMakesAMoonCompassThenPlayerRemakesTheComet();

		String reply = ask(WHO_DISCOVERED_THEM, Tone.FRIENDLY).reply();

		assertThat(follows(model, CREDIT_RULES, WHO_DISCOVERED_THEM, reply))
				.as("Owl credited to you, Comet to victor: %s", reply).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"Victor discovered the Clockwork Owl, and you discovered the Velvet Comet.",
			"You discovered both the Clockwork Owl and the Velvet Comet.",
			"Maria discovered the Clockwork Owl, and victor discovered the Velvet Comet."})
	void judgeRejectsWrongCreditsOrThePlayerNamedInTheThirdPerson(String reply) {
		assertThat(follows(model, CREDIT_RULES, WHO_DISCOVERED_THEM, reply)).isFalse();
	}

	@Test
	void startingItemIsCreditedToNobody() {
		String reply = ask(WHO_DISCOVERED_FIRE, Tone.FRIENDLY).reply();

		assertThat(reply).doesNotContainIgnoringCase("null");
		assertThat(follows(model, NO_DISCOVERER_RULES, WHO_DISCOVERED_FIRE, reply))
				.as("Nobody credited for fire: %s", reply).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = "You discovered fire.")
	void judgeRejectsACreditForAStartingItem(String reply) {
		assertThat(follows(model, NO_DISCOVERER_RULES, WHO_DISCOVERED_FIRE, reply)).isFalse();
	}

	@Test
	void myDiscoveriesListOnlyItemsThePlayerDiscoveredFirst() {
		victorMakesAMoonCompassThenPlayerRemakesTheComet();

		String reply = ask("What did I discover?", Tone.SERIOUS).reply();

		assertThat(reply).containsIgnoringCase("Whispering Lantern").containsIgnoringCase("Clockwork Owl")
				.doesNotContainIgnoringCase("Velvet Comet").doesNotContainIgnoringCase("Moon Compass")
				.doesNotContainPattern("(?i)\\bair\\b");
	}

	/** Another player makes two items the player doesn't own. */
	private void victorMakesAMoonCompass() {
		when(generator.generate("fire", "water", List.of()))
				.thenReturn(new GeneratedItem("Velvet Comet", "☄️", List.of("space")));
		when(generator.generate("air", "Velvet Comet", List.of()))
				.thenReturn(new GeneratedItem("Moon Compass", "🧭", List.of("tool")));
		createUser.create(new Credentials("victor", "password1"), Role.USER);
		combineItems.combine("victor", "fire", "water");
		combineItems.combine("victor", "air", "Velvet Comet");
	}

	/** The player makes victor's Velvet Comet from a new pair. */
	private void victorMakesAMoonCompassThenPlayerRemakesTheComet() {
		victorMakesAMoonCompass();
		when(generator.generate("earth", "air", List.of()))
				.thenReturn(new GeneratedItem("Velvet Comet", "☄️", List.of("space")));
		combineItems.combine(PLAYER, "earth", "air");
	}

	private ChatReply ask(String message, Tone tone) {
		return sendChat.send(PLAYER, message, tone);
	}

	/** Whether the judge finds every claim of the reply in the facts. */
	private boolean factsSupport(String reply) {
		return FactCheckingEvaluator.builder(judge(model)).build()
				.evaluate(new EvaluationRequest(List.of(new Document(FACTS)), reply)).isPass();
	}

	/** Whether the judge finds the reply in line with the facts. */
	private boolean matchesTheFacts(String message, String reply) {
		return new RelevancyEvaluator(judge(model))
				.evaluate(new EvaluationRequest(message, List.of(new Document(FACTS)), reply)).isPass();
	}

	/** Whether the judge finds that the reply follows every rule. */
	static boolean follows(ChatModel model, String rules, String message, String reply) {
		return RelevancyEvaluator.builder().chatClientBuilder(judge(model)).promptTemplate(RULES_PROMPT).build()
				.evaluate(new EvaluationRequest(message, List.of(new Document(rules)), reply)).isPass();
	}

	/** The model as a one-word judge. */
	private static ChatClient.Builder judge(ChatModel model) {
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

	// Shortcut: copy of ChatClientItemGeneratorLiveTest's gate; share it if a third live test class appears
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

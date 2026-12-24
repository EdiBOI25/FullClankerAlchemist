package fullclanker.alchemist.adapter.in;

import com.jayway.jsonpath.JsonPath;
import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.adapter.in.GameTools.PlayerItemMatch;
import fullclanker.alchemist.adapter.in.GameTools.PlayerRecipe;
import fullclanker.alchemist.adapter.in.GameTools.ToolError;
import fullclanker.alchemist.domain.dto.ChatEvent;
import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemSearchResult;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.exception.AiServiceUnavailableException;
import fullclanker.alchemist.domain.exception.ItemGenerationException;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.in.FindItems;
import fullclanker.alchemist.domain.port.in.FindRecipes;
import fullclanker.alchemist.domain.port.in.SearchItems;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import fullclanker.alchemist.domain.port.out.TagRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Every test starts from the same world (see {@link #createWorld()}):
 * <ul>
 * <li>both players own the base items: fire (hot), water (fluid), earth (solid), air (gas)</li>
 * <li>player also owns steam (gas, hot), from fire + water</li>
 * <li>other also owns lava (hot, fluid), from fire + earth, and obsidian (solid), from water + lava</li>
 * </ul>
 * The obsidian recipe is saved before the lava one, so listing the recipes that make lava first isn't just id order.
 */
@SpringBootTest
@Import(TestPlayer.class)
@Transactional
class GameToolsTest {

	private static final String PLAYER = TestPlayer.USERNAME;
	private static final String OTHER = TestPlayer.OTHER_USERNAME;

	private static final List<String> PLAYER_ITEMS = List.of("fire", "water", "earth", "air", "steam");
	private static final List<String> OTHER_ITEMS = List.of("fire", "water", "earth", "air", "lava", "obsidian");
	private static final List<String> ALL_ITEMS = List.of("fire", "water", "earth", "air", "steam", "lava", "obsidian");

	private static final ToolError BAD_ITEM = new ToolError("Item must be 1 to 50 characters");
	private static final ToolError BAD_TAG = new ToolError("Tag fields must be valid");
	private static final ToolError BAD_SCOPE = new ToolError("Scope must be mine or all");
	private static final ToolError LIMIT = new ToolError("Limit reached: at most 5 tool calls per message");
	private static final ToolError COMBINE_LIMIT = new ToolError("Limit reached: at most 1 combine per message");
	private static final ToolError BAD_QUERY = new ToolError("Query must be 1 to 100 characters");
	private static final ToolError SEARCH_DOWN = new ToolError(
			"Item search is unavailable. Don't search again for this message; use list_items instead");

	private static final String HOT = "something hot";
	private static final String PUT_OUT_FIRE = "something to put out a fire";

	@Autowired
	private GameTools tools;

	@Autowired
	private ToolCallingManager toolCallingManager;

	@Autowired
	private ItemRepository items;

	@Autowired
	private TagRepository tags;

	@Autowired
	private RecipeRepository recipes;

	@Autowired
	private UserRepository users;

	@Autowired
	private UserItemRepository userItems;

	@MockitoBean
	private ItemGenerator generator;

	@MockitoBean
	private SearchItems searchItems;

	@BeforeEach
	void createWorld() {
		User player = users.findByUsernameIgnoreCase(PLAYER).orElseThrow();
		User other = users.findByUsernameIgnoreCase(OTHER).orElseThrow();
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();

		Item steam = saveItemOwnedBy(player, new Item("steam", "🌫️", Set.of(tag("gas"), tag("hot")), player));
		Item lava = saveItemOwnedBy(other, new Item("lava", "🌋", Set.of(tag("hot"), tag("fluid")), other));
		Item obsidian = saveItemOwnedBy(other, new Item("obsidian", "🪨", Set.of(tag("solid")), other));

		recipes.saveAndFlush(new Recipe(fire, water, steam, player));
		recipes.saveAndFlush(new Recipe(water, lava, obsidian, other));
		recipes.saveAndFlush(new Recipe(fire, earth, lava, other));
	}

	// list_items

	@Test
	void listItemsDefaultsToMyCollection() {
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"mine", "MINE", " Mine "})
	void listItemsWithScopeMineListsMyCollection(String scope) {
		assertThat(itemNames(tools.listItems(scope, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"all", "ALL", " All "})
	void listItemsWithScopeAllListsEveryItem(String scope) {
		assertThat(itemNames(tools.listItems(scope, null, contextOf(PLAYER)))).isEqualTo(ALL_ITEMS);
	}

	@Test
	void listItemsKeepsMyItemsWithEveryTag() {
		assertThat(itemNames(tools.listItems(null, List.of("hot"), contextOf(PLAYER))))
				.containsExactly("fire", "steam");
		assertThat(itemNames(tools.listItems(null, List.of(" HOT ", "Gas"), contextOf(PLAYER))))
				.containsExactly("steam");
	}

	@Test
	void listItemsWithScopeAllKeepsEveryItemWithEveryTag() {
		assertThat(itemNames(tools.listItems("all", List.of("hot"), contextOf(PLAYER))))
				.containsExactly("fire", "steam", "lava");
		assertThat(itemNames(tools.listItems("all", List.of("hot", "fluid"), contextOf(PLAYER))))
				.containsExactly("lava");
	}

	@Test
	void listItemsWithNoTagsListsTheWholeScope() {
		assertThat(itemNames(tools.listItems(null, List.of(), contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "   ", "abcdefghijklmnopqrstuvwxyzabcde"})
	void listItemsRejectsABlankOrTooLongTag(String tag) {
		assertThat(tools.listItems(null, List.of("hot", tag), contextOf(PLAYER))).isEqualTo(BAD_TAG);
	}

	@Test
	void listItemsRejectsANullTag() {
		assertThat(tools.listItems(null, Arrays.asList("hot", null), contextOf(PLAYER))).isEqualTo(BAD_TAG);
	}

	@Test
	void listItemsAcceptsA30CharacterTag() {
		assertThat(tools.listItems(null, List.of("abcdefghijklmnopqrstuvwxyzabcd"), contextOf(PLAYER)))
				.isEqualTo(List.of());
	}

	@Test
	void listItemsRejectsAnUnknownScope() {
		assertThat(tools.listItems("everyone", null, contextOf(PLAYER))).isEqualTo(BAD_SCOPE);
	}

	// get_recipes

	@Test
	void getRecipesDefaultsToMyRecipes() {
		assertThat(recipeResults(tools.getRecipes(null, null, contextOf(PLAYER)))).containsExactly("steam");
	}

	@ParameterizedTest
	@ValueSource(strings = {"all", "ALL", " All "})
	void getRecipesWithScopeAllListsEveryRecipe(String scope) {
		assertThat(recipeResults(tools.getRecipes(null, scope, contextOf(PLAYER))))
				.containsExactly("steam", "obsidian", "lava");
	}

	@Test
	void getRecipesForAnItemListsTheRecipesThatMakeItFirst() {
		assertThat(recipeResults(tools.getRecipes(" Lava ", "all", contextOf(PLAYER))))
				.containsExactly("lava", "obsidian");
	}

	@Test
	void getRecipesForAnItemWithScopeMineListsOnlyMyRecipes() {
		assertThat(recipeResults(tools.getRecipes("water", null, contextOf(PLAYER)))).containsExactly("steam");
		assertThat(tools.getRecipes("lava", null, contextOf(PLAYER))).isEqualTo(List.of());
	}

	@Test
	void getRecipesForAnUnknownItemIsEmpty() {
		assertThat(tools.getRecipes("unknown", "all", contextOf(PLAYER))).isEqualTo(List.of());
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "   ", "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxy"})
	void getRecipesRejectsABlankOrTooLongItem(String item) {
		assertThat(tools.getRecipes(item, null, contextOf(PLAYER))).isEqualTo(BAD_ITEM);
	}

	@Test
	void getRecipesAcceptsA50CharacterItem() {
		assertThat(tools.getRecipes("abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwx", null, contextOf(PLAYER)))
				.isEqualTo(List.of());
	}

	@Test
	void getRecipesRejectsAnUnknownScope() {
		assertThat(tools.getRecipes(null, "everyone", contextOf(PLAYER))).isEqualTo(BAD_SCOPE);
	}

	@Test
	void getRecipesTellsTheModelWhichItemsOfEachRecipeThePlayerLacks() {
		assertThat(notOwned("{\"item\":\"lava\",\"scope\":\"all\"}", contextOf(PLAYER)))
				.containsExactly(List.of("lava"), List.of("lava", "obsidian"));
		assertThat(notOwned("{\"item\":\"steam\",\"scope\":\"all\"}", contextOf(PLAYER))).containsExactly(List.of());
		assertThat(notOwned("{\"item\":\"steam\",\"scope\":\"all\"}", contextOf(OTHER))).containsExactly(List.of("steam"));
	}

	@Test
	void getRecipesNamesAMissingItemUsedTwiceOnlyOnce() {
		otherMakes("Glass", "lava", "lava");

		assertThat(notOwned("{\"item\":\"Glass\",\"scope\":\"all\"}", contextOf(PLAYER)))
				.containsExactly(List.of("lava", "Glass"));
	}

	@Test
	void aRecipeChainWithThreeMissingIngredientsFitsInOneMessage() {
		otherMakes("Glass", "earth", "earth");
		otherMakes("Star Dust", "air", "Glass");
		otherMakes("Velvet Comet", "fire", "Star Dust");
		otherMakes("Moon Compass", "air", "Velvet Comet");
		ChatTurn turn = new ChatTurn(PLAYER);
		ToolContext context = contextOf(turn);

		assertThat(notOwned("{\"item\":\"Moon Compass\",\"scope\":\"all\"}", context).getFirst())
				.containsExactly("Velvet Comet", "Moon Compass");
		assertThat(notOwned("{\"item\":\"Velvet Comet\",\"scope\":\"all\"}", context).getFirst())
				.containsExactly("Star Dust", "Velvet Comet");
		assertThat(notOwned("{\"item\":\"Star Dust\",\"scope\":\"all\"}", context).getFirst())
				.containsExactly("Glass", "Star Dust");
		assertThat(notOwned("{\"item\":\"Glass\",\"scope\":\"all\"}", context).getFirst())
				.containsExactly("Glass");
		assertThat(turn.refusedToolCalls()).isZero();
	}

	// combine

	@Test
	void combiningANewPairAddsTheResultAndCollectsIt() {
		when(generator.generate("water", "earth", List.of())).thenReturn(new GeneratedItem("Mud", "🟤", List.of("solid", "wet")));
		ChatTurn turn = new ChatTurn(PLAYER);

		CombineResult result = combineResult(tools.combine("Earth", " water ", contextOf(turn)));

		assertThat(result.item().name()).isEqualTo("Mud");
		assertThat(result.newForUser()).isTrue();
		assertThat(result.firstDiscovery()).isTrue();
		assertThat(turn.combined()).containsExactly(result);
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER))))
				.containsExactly("fire", "water", "earth", "air", "steam", "Mud");
	}

	@Test
	void combiningAKnownRecipeIDontOwnTheResultOfAddsItWithoutTheAi() {
		CombineResult result = combineResult(tools.combine("fire", "earth", contextOf(PLAYER)));

		assertThat(result.item().name()).isEqualTo("lava");
		assertThat(result.newForUser()).isTrue();
		assertThat(result.firstDiscovery()).isFalse();
		verifyNoInteractions(generator);
	}

	@Test
	void combiningAKnownRecipeIAlreadyOwnTheResultOfChangesNothing() {
		CombineResult result = combineResult(tools.combine("water", "fire", contextOf(PLAYER)));

		assertThat(result.item().name()).isEqualTo("steam");
		assertThat(result.newForUser()).isFalse();
		assertThat(result.firstDiscovery()).isFalse();
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@Test
	void combiningAnItemIDontOwnIsReportedAsUnknown() {
		ChatTurn turn = new ChatTurn(PLAYER);

		assertThat(tools.combine("lava", "water", contextOf(turn)))
				.isEqualTo(new ToolError("Unknown item: lava"));
		assertThat(turn.combined()).isEmpty();
		verifyNoInteractions(generator);
	}

	@Test
	void combiningAnUnknownItemIsReported() {
		assertThat(tools.combine("water", "watr", contextOf(PLAYER))).isEqualTo(new ToolError("Unknown item: watr"));
		verifyNoInteractions(generator);
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {"   ", "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxy"})
	void combineRejectsAMissingBlankOrTooLongName(String name) {
		assertThat(tools.combine(name, "water", contextOf(PLAYER))).isEqualTo(BAD_ITEM);
		assertThat(tools.combine("water", name, contextOf(PLAYER))).isEqualTo(BAD_ITEM);
		verifyNoInteractions(generator);
	}

	@Test
	void anAiServiceThatIsDownIsReportedAndChangesNothing() {
		when(generator.generate("water", "earth", List.of())).thenThrow(new AiServiceUnavailableException(
				"AI service is unavailable for water + earth, try again later", new RuntimeException("refused")));
		ChatTurn turn = new ChatTurn(PLAYER);

		assertThat(tools.combine("water", "earth", contextOf(turn)))
				.isEqualTo(new ToolError("AI service is unavailable for water + earth, try again later"));
		assertThat(turn.combined()).isEmpty();
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@Test
	void anAiErrorIsReportedAndChangesNothing() {
		when(generator.generate("water", "earth", List.of()))
				.thenThrow(new ItemGenerationException("AI call failed for water + earth"));
		ChatTurn turn = new ChatTurn(PLAYER);

		assertThat(tools.combine("water", "earth", contextOf(turn)))
				.isEqualTo(new ToolError("AI call failed for water + earth"));
		assertThat(turn.combined()).isEmpty();
		assertThat(turn.combineRan()).isTrue();
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@Test
	void aSecondCombineIsRefusedWithoutCallingTheAi() {
		ChatTurn turn = new ChatTurn(PLAYER);
		ToolContext context = contextOf(turn);
		CombineResult steam = combineResult(tools.combine("fire", "water", context));

		assertThat(tools.combine("water", "earth", context)).isEqualTo(COMBINE_LIMIT);
		verifyNoInteractions(generator);
		assertThat(turn.combined()).containsExactly(steam);
		assertThat(turn.toolCalls()).isEqualTo(2);
		assertThat(turn.refusedToolCalls()).isZero();
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@Test
	void aFailedCombineUsesUpTheMessagesCombine() {
		ToolContext context = contextOf(PLAYER);
		assertThat(tools.combine("water", "watr", context)).isEqualTo(new ToolError("Unknown item: watr"));

		assertThat(tools.combine("fire", "water", context)).isEqualTo(COMBINE_LIMIT);
	}

	@Test
	void aRejectedNameDoesNotUseUpTheMessagesCombine() {
		ChatTurn turn = new ChatTurn(PLAYER);
		ToolContext context = contextOf(turn);
		assertThat(tools.combine("", "water", context)).isEqualTo(BAD_ITEM);
		assertThat(turn.combineRan()).isFalse();

		assertThat(combineResult(tools.combine("fire", "water", context)).item().name()).isEqualTo("steam");
	}

	@Test
	void aCombinePastTheCallLimitIsRefusedAndChangesNothing() {
		ChatTurn turn = new ChatTurn(PLAYER);
		ToolContext context = contextOf(turn);
		for (int call = 0; call < 5; call++) {
			tools.listItems(null, null, context);
		}

		assertThat(tools.combine("water", "earth", context)).isEqualTo(LIMIT);
		verifyNoInteractions(generator);
		assertThat(turn.combined()).isEmpty();
		assertThat(turn.combineRan()).isFalse();
		assertThat(turn.refusedToolCalls()).isEqualTo(1);
	}

	@Test
	void combiningChangesOnlyTheTurnsUsersCollection() {
		when(generator.generate("water", "earth", List.of())).thenReturn(new GeneratedItem("Mud", "🟤", List.of("solid", "wet")));

		combineResult(tools.combine("water", "earth", contextOf(OTHER)));

		assertThat(itemNames(tools.listItems(null, null, contextOf(OTHER))))
				.containsExactly("fire", "water", "earth", "air", "lava", "obsidian", "Mud");
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	// search_items

	@ParameterizedTest
	@MethodSource("ownedHotItems")
	void searchItemsWithScopeAllTellsWhichMatchesTheUserOwns(String username, List<Boolean> owned) {
		searchFindsHotItems(username);

		assertThat(matches(tools.searchItems(HOT, "all", contextOf(username))))
				.extracting(found -> found.item().name(), found -> found.item().score(), PlayerItemMatch::owned)
				.containsExactly(tuple("lava", 0.82, owned.get(0)), tuple("steam", 0.71, owned.get(1)),
						tuple("fire", 0.69, owned.get(2)));
	}

	static Stream<Arguments> ownedHotItems() {
		return Stream.of(
				Arguments.of(PLAYER, List.of(false, true, true)),
				Arguments.of(OTHER, List.of(true, false, true)));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"mine", "MINE", " Mine "})
	void searchItemsWithScopeMineSearchesMyCollectionAndIOwnEveryMatch(String scope) {
		when(searchItems.search(PLAYER, Scope.MINE, PUT_OUT_FIRE))
				.thenReturn(List.of(match("water", 0.78), match("earth", 0.54)));

		assertThat(matches(tools.searchItems(PUT_OUT_FIRE, scope, contextOf(PLAYER))))
				.extracting(found -> found.item().name(), found -> found.item().score(), PlayerItemMatch::owned)
				.containsExactly(tuple("water", 0.78, true), tuple("earth", 0.54, true));
	}

	@ParameterizedTest
	@ValueSource(strings = {"all", "ALL", " All "})
	void searchItemsStripsTheQueryBeforeSearchingEveryItem(String scope) {
		tools.searchItems("  something hot \n", scope, contextOf(PLAYER));

		verify(searchItems).search(PLAYER, Scope.ALL, HOT);
	}

	@ParameterizedTest
	@MethodSource("badQueries")
	void searchItemsRejectsAMissingBlankOrTooLongQuery(String query) {
		assertThat(tools.searchItems(query, "all", contextOf(PLAYER))).isEqualTo(BAD_QUERY);
		verifyNoInteractions(searchItems);
	}

	static Stream<String> badQueries() {
		return Stream.of(null, "", "   ", "a".repeat(101), "🔥".repeat(101));
	}

	/** reason: the limit counts code points like GET /items/search, so 100 emoji (200 chars) still fit. */
	@ParameterizedTest
	@MethodSource("longestQueries")
	void searchItemsAcceptsA100CodePointQuery(String query) {
		assertThat(tools.searchItems(" " + query + " ", null, contextOf(PLAYER))).isEqualTo(List.of());
		verify(searchItems).search(PLAYER, Scope.MINE, query);
	}

	static Stream<String> longestQueries() {
		return Stream.of("a".repeat(100), "🔥".repeat(100));
	}

	@Test
	void searchItemsRejectsAnUnknownScope() {
		assertThat(tools.searchItems(HOT, "everyone", contextOf(PLAYER))).isEqualTo(BAD_SCOPE);
		verifyNoInteractions(searchItems);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void aSearchWhileQdrantOrOllamaIsDownIsReportedAndLoggedWithoutTheQuery(CapturedOutput output) {
		when(searchItems.search(PLAYER, Scope.ALL, PUT_OUT_FIRE))
				.thenThrow(new ItemSearchUnavailableException("Qdrant or Ollama failed: UNAVAILABLE"));
		List<ChatEvent> events = new ArrayList<>();
		ChatTurn turn = new ChatTurn(PLAYER, events::add);

		assertThat(tools.searchItems(PUT_OUT_FIRE, "all", contextOf(turn))).isEqualTo(SEARCH_DOWN);
		assertThat(events).containsExactly(new ChatEvent.Status("searching for " + PUT_OUT_FIRE));
		assertThat(turn.toolCalls()).isEqualTo(1);
		assertThat(output.getAll().lines()).anyMatch(line -> line.contains("WARN")
				&& line.contains("Item search unavailable: Qdrant or Ollama failed: UNAVAILABLE"));
		assertThat(output).doesNotContain(PUT_OUT_FIRE);
	}

	// tool context and limits

	@Test
	void toolsActOnlyAsTheTurnsUser() {
		assertThat(itemNames(tools.listItems(null, null, contextOf(OTHER)))).isEqualTo(OTHER_ITEMS);
		assertThat(recipeResults(tools.getRecipes(null, null, contextOf(OTHER)))).containsExactly("obsidian", "lava");
	}

	@Test
	void aToolWithoutAToolContextFails() {
		assertThatThrownBy(() -> tools.listItems(null, null, null))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void aToolWithoutAChatTurnInItsContextFails() {
		assertThatThrownBy(() -> tools.getRecipes(null, null, new ToolContext(Map.of("username", PLAYER))))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void anIllegalArgumentExceptionFromAPortFailsTheRequest() {
		FindItems failing = mock(FindItems.class);
		when(failing.findAll(any(), any())).thenThrow(new IllegalArgumentException("Internal failure"));
		GameTools toolsWithFailingPort = new GameTools(failing, mock(FindRecipes.class), mock(CombineItems.class),
				mock(SearchItems.class));

		assertThatThrownBy(() -> toolsWithFailingPort.listItems(null, null, contextOf(PLAYER)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("Internal failure");
	}

	@Test
	void anExceptionThrownInAToolFailsTheRequestInsteadOfReachingTheModel() {
		ToolContext withoutTurn = new ToolContext(Map.of("username", PLAYER));

		assertThatThrownBy(() -> runToolCalls(withoutTurn, toolCall("list_items", "{}")))
				.isInstanceOf(ToolExecutionException.class)
				.hasCauseInstanceOf(IllegalStateException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"tags\":\"hot\"}", "{\"tags\":[\"hot\""})
	void argumentsThatDontFitTheToolGoBackToTheModel(String arguments) {
		List<ToolResponse> responses = runToolCalls(contextOf(PLAYER), toolCall("list_items", arguments));

		assertThat(responses).extracting(ToolResponse::responseData)
				.containsExactly("{\"error\":\"Invalid arguments for list_items: send them as its parameters describe\"}");
	}

	@Test
	void everyCallPastTheLimitInAMessageReachesTheModelAsOurLimitError() {
		ChatTurn turn = new ChatTurn(PLAYER);

		List<ToolResponse> responses = runToolCalls(contextOf(turn),
				Collections.nCopies(8, toolCall("list_items", "{}")));

		assertThat(responses).hasSize(8);
		assertThat(responses.subList(0, 5))
				.allSatisfy(response -> assertThat(response.responseData()).contains("\"name\":\"steam\""));
		assertThat(responses.subList(5, 8)).extracting(ToolResponse::responseData)
				.containsOnly("{\"error\":\"" + LIMIT.error() + "\"}");
		assertThat(turn.toolCalls()).isEqualTo(5);
		assertThat(turn.refusedToolCalls()).isEqualTo(3);
	}

	@Test
	void everyCombinePastTheLimitInAMessageReachesTheModelAsOurLimitError() {
		ChatTurn turn = new ChatTurn(PLAYER);

		List<ToolResponse> responses = runToolCalls(contextOf(turn), List.of(
				toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"),
				toolCall("combine", "{\"a\":\"water\",\"b\":\"earth\"}"),
				toolCall("combine", "{\"a\":\"water\",\"b\":\"air\"}")));

		assertThat(responses).hasSize(3);
		assertThat(responses.get(0).responseData()).contains("\"name\":\"steam\"");
		assertThat(responses.subList(1, 3)).extracting(ToolResponse::responseData)
				.containsOnly("{\"error\":\"" + COMBINE_LIMIT.error() + "\"}");
		verifyNoInteractions(generator);
		assertThat(turn.combined()).extracting(result -> result.item().name()).containsExactly("steam");
		assertThat(itemNames(tools.listItems(null, null, contextOf(PLAYER)))).isEqualTo(PLAYER_ITEMS);
	}

	@Test
	void theSixthCallIsRefused() {
		ChatTurn turn = new ChatTurn(PLAYER);
		ToolContext context = contextOf(turn);
		for (int call = 0; call < 3; call++) {
			assertThat(itemNames(tools.listItems(null, null, context))).isEqualTo(PLAYER_ITEMS);
		}
		for (int call = 0; call < 2; call++) {
			assertThat(recipeResults(tools.getRecipes(null, null, context))).containsExactly("steam");
		}
		assertThat(turn.refusedToolCalls()).isZero();

		assertThat(tools.getRecipes(null, null, context)).isEqualTo(LIMIT);
		assertThat(tools.listItems(null, null, context)).isEqualTo(LIMIT);
		assertThat(turn.toolCalls()).isEqualTo(5);
		assertThat(turn.refusedToolCalls()).isEqualTo(2);
	}

	@Test
	void aRejectedInputCountsTowardTheLimit() {
		ToolContext context = contextOf(PLAYER);
		for (int call = 0; call < 5; call++) {
			assertThat(tools.listItems("everyone", null, context)).isEqualTo(BAD_SCOPE);
		}

		assertThat(tools.listItems(null, null, context)).isEqualTo(LIMIT);
	}

	@Test
	void searchesCountTowardTheLimit() {
		searchFindsHotItems(PLAYER);
		ChatTurn turn = new ChatTurn(PLAYER);
		ToolContext context = contextOf(turn);
		for (int call = 0; call < 5; call++) {
			assertThat(matches(tools.searchItems(HOT, "all", context))).hasSize(3);
		}

		assertThat(tools.listItems(null, null, context)).isEqualTo(LIMIT);
		assertThat(turn.toolCalls()).isEqualTo(5);
	}

	@Test
	void aSearchPastTheCallLimitIsRefusedWithoutSearching() {
		List<ChatEvent> events = new ArrayList<>();
		ChatTurn turn = new ChatTurn(PLAYER, events::add);
		ToolContext context = contextOf(turn);
		for (int call = 0; call < 5; call++) {
			tools.listItems(null, null, context);
		}
		events.clear();

		assertThat(tools.searchItems(HOT, "all", context)).isEqualTo(LIMIT);
		verifyNoInteractions(searchItems);
		assertThat(events).isEmpty();
		assertThat(turn.refusedToolCalls()).isEqualTo(1);
	}

	// registration, as the chat client sees the tools

	@Test
	void toolsAreRegisteredUnderTheirChatNamesWithoutTheContextParameter() {
		ToolCallback[] callbacks = ToolCallbacks.from(tools);

		assertThat(callbacks)
				.extracting(callback -> callback.getToolDefinition().name())
				.containsExactlyInAnyOrder("list_items", "get_recipes", "combine", "search_items");
		assertThat(callbacks)
				.allSatisfy(callback -> assertThat(callback.getToolDefinition().inputSchema()).doesNotContain("toolContext"));
	}

	@Test
	void theModelsJsonArgumentsReachTheToolAndErrorsComeBackAsJson() {
		when(generator.generate("water", "earth", List.of())).thenReturn(new GeneratedItem("Mud", "🟤", List.of("solid", "wet")));

		assertThat(callback("list_items").call("{\"scope\":\"mine\",\"tags\":[\"hot\"]}", contextOf(PLAYER)))
				.contains("\"name\":\"fire\"", "\"name\":\"steam\"")
				.doesNotContain("\"name\":\"water\"", "\"name\":\"lava\"");
		assertThat(callback("get_recipes").call("{\"item\":\"\"}", contextOf(PLAYER)))
				.contains("\"error\":\"Item must be 1 to 50 characters\"");
		assertThat(callback("combine").call("{\"a\":\"earth\",\"b\":\"water\"}", contextOf(PLAYER)))
				.contains("\"name\":\"Mud\"", "\"newForUser\":true", "\"firstDiscovery\":true");
	}

	@Test
	void searchItemsGivesTheModelEachMatchsScoreAndWhetherThePlayerOwnsIt() {
		searchFindsHotItems(PLAYER);

		String json = callback("search_items").call("{\"query\":\"something hot\",\"scope\":\"all\"}", contextOf(PLAYER));

		assertThat(JsonPath.<List<String>>read(json, "$[*].item.name")).containsExactly("lava", "steam", "fire");
		assertThat(JsonPath.<List<Double>>read(json, "$[*].item.score")).containsExactly(0.82, 0.71, 0.69);
		assertThat(JsonPath.<List<Boolean>>read(json, "$[*].owned")).containsExactly(false, true, true);
	}

	// status and combined events

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = {
			"-   | -   | looking at your items",
			"all | -   | looking at everyone's items",
			"-   | hot | looking at your items tagged hot"})
	void listItemsReportsWhatItLooksAt(String scope, String tag, String status) {
		List<ChatEvent> events = new ArrayList<>();

		tools.listItems(scope, tag == null ? null : List.of(tag), contextOf(new ChatTurn(PLAYER, events::add)));

		assertThat(events).containsExactly(new ChatEvent.Status(status));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = {
			"-        | -   | looking up your recipes",
			"-        | all | looking up everyone's recipes",
			"' steam' | -   | looking up recipes for steam"})
	void getRecipesReportsWhatItLooksUp(String item, String scope, String status) {
		List<ChatEvent> events = new ArrayList<>();

		tools.getRecipes(item, scope, contextOf(new ChatTurn(PLAYER, events::add)));

		assertThat(events).containsExactly(new ChatEvent.Status(status));
	}

	@Test
	void combineReportsItsStatusThenItsResult() {
		List<ChatEvent> events = new ArrayList<>();

		CombineResult steam = combineResult(tools.combine(" fire", "water ", contextOf(new ChatTurn(PLAYER, events::add))));

		assertThat(events).containsExactly(new ChatEvent.Status("combining fire + water"), new ChatEvent.Combined(steam));
	}

	@Test
	void aFailedCombineReportsOnlyItsStatus() {
		List<ChatEvent> events = new ArrayList<>();

		tools.combine("water", "watr", contextOf(new ChatTurn(PLAYER, events::add)));

		assertThat(events).containsExactly(new ChatEvent.Status("combining water + watr"));
	}

	@Test
	void aCallPastTheCallLimitReportsNothing() {
		List<ChatEvent> events = new ArrayList<>();
		ToolContext context = contextOf(new ChatTurn(PLAYER, events::add));
		for (int call = 0; call < 5; call++) {
			tools.listItems(null, null, context);
		}
		events.clear();

		assertThat(tools.listItems(null, null, context)).isEqualTo(LIMIT);
		assertThat(events).isEmpty();
	}

	@Test
	void aSecondCombineRefusedByTheCombineLimitReportsNothing() {
		List<ChatEvent> events = new ArrayList<>();
		ToolContext context = contextOf(new ChatTurn(PLAYER, events::add));
		combineResult(tools.combine("fire", "water", context));
		events.clear();

		assertThat(tools.combine("fire", "water", context)).isEqualTo(COMBINE_LIMIT);
		assertThat(events).isEmpty();
	}

	@Test
	void callsWithBadInputReportNothing() {
		List<ChatEvent> events = new ArrayList<>();
		ToolContext context = contextOf(new ChatTurn(PLAYER, events::add));

		assertThat(tools.combine("", "water", context)).isEqualTo(BAD_ITEM);
		assertThat(tools.listItems("nope", null, context)).isEqualTo(BAD_SCOPE);
		assertThat(tools.getRecipes(" ", null, context)).isEqualTo(BAD_ITEM);
		assertThat(events).isEmpty();
	}

	@Test
	void searchItemsReportsWhatItSearchesFor() {
		List<ChatEvent> events = new ArrayList<>();

		tools.searchItems(" something hot ", "all", contextOf(new ChatTurn(PLAYER, events::add)));

		assertThat(events).containsExactly(new ChatEvent.Status("searching for something hot"));
	}

	@Test
	void searchItemsWithBadInputReportsNothing() {
		List<ChatEvent> events = new ArrayList<>();
		ToolContext context = contextOf(new ChatTurn(PLAYER, events::add));

		assertThat(tools.searchItems(" ", null, context)).isEqualTo(BAD_QUERY);
		assertThat(tools.searchItems(HOT, "everyone", context)).isEqualTo(BAD_SCOPE);
		assertThat(events).isEmpty();
	}

	private ToolCallback callback(String name) {
		return Arrays.stream(ToolCallbacks.from(tools))
				.filter(callback -> callback.getToolDefinition().name().equals(name))
				.findFirst()
				.orElseThrow();
	}

	/** Runs the calls the way the chat client does after a model reply, and returns the answers sent back to the model. */
	private List<ToolResponse> runToolCalls(ToolContext context, List<AssistantMessage.ToolCall> calls) {
		ToolCallingChatOptions options = ToolCallingChatOptions.builder()
				.toolCallbacks(ToolCallbacks.from(tools))
				.toolContext(context.getContext())
				.build();
		Prompt prompt = new Prompt(List.of(new UserMessage("What can I make?")), options);
		AssistantMessage reply = AssistantMessage.builder().content("").toolCalls(calls).build();

		List<Message> history = toolCallingManager.executeToolCalls(prompt, new ChatResponse(List.of(new Generation(reply))))
				.conversationHistory();
		return ((ToolResponseMessage) history.getLast()).getResponses();
	}

	private List<ToolResponse> runToolCalls(ToolContext context, AssistantMessage.ToolCall call) {
		return runToolCalls(context, List.of(call));
	}

	private static AssistantMessage.ToolCall toolCall(String name, String arguments) {
		return new AssistantMessage.ToolCall("call-" + name, "function", name, arguments);
	}

	private static ToolContext contextOf(String username) {
		return contextOf(new ChatTurn(username));
	}

	private static ToolContext contextOf(ChatTurn turn) {
		return new ToolContext(Map.of(ChatTurn.CONTEXT_KEY, turn));
	}

	@SuppressWarnings("unchecked")
	private static List<String> itemNames(Object result) {
		assertThat(result).isInstanceOf(List.class);
		return ((List<ItemDto>) result).stream().map(ItemDto::name).toList();
	}

	@SuppressWarnings("unchecked")
	private static List<String> recipeResults(Object result) {
		assertThat(result).isInstanceOf(List.class);
		return ((List<PlayerRecipe>) result).stream().map(found -> found.recipe().result().name()).toList();
	}

	/** Each recipe's notOwned names in get_recipes' JSON, as the model reads them. */
	private List<List<String>> notOwned(String arguments, ToolContext context) {
		return JsonPath.read(callback("get_recipes").call(arguments, context), "$[*].notOwned");
	}

	@SuppressWarnings("unchecked")
	private static List<PlayerItemMatch> matches(Object result) {
		assertThat(result).isInstanceOf(List.class);
		return (List<PlayerItemMatch>) result;
	}

	/** The search for "something hot" in every item finds lava (the other player's), steam (the player's) and fire. */
	private void searchFindsHotItems(String username) {
		when(searchItems.search(username, Scope.ALL, HOT))
				.thenReturn(List.of(match("lava", 0.82), match("steam", 0.71), match("fire", 0.69)));
	}

	/** A saved item as the search port returns it. */
	private ItemSearchResult match(String name, double score) {
		return ItemSearchResult.of(ItemDto.from(items.findByNameIgnoreCase(name).orElseThrow()), score);
	}

	private static CombineResult combineResult(Object result) {
		assertThat(result).isInstanceOf(CombineResult.class);
		return (CombineResult) result;
	}

	/** The other player makes a new item from two existing ones. */
	private void otherMakes(String result, String a, String b) {
		User other = users.findByUsernameIgnoreCase(OTHER).orElseThrow();
		Item made = saveItemOwnedBy(other, new Item(result, "✨", Set.of(tag("solid")), other));
		recipes.saveAndFlush(new Recipe(items.findByNameIgnoreCase(a).orElseThrow(),
				items.findByNameIgnoreCase(b).orElseThrow(), made, other));
	}

	private Tag tag(String name) {
		return tags.findByName(name).orElseThrow();
	}

	private Item saveItemOwnedBy(User owner, Item item) {
		Item saved = items.save(item);
		userItems.addIfMissing(owner, saved);
		return saved;
	}

}

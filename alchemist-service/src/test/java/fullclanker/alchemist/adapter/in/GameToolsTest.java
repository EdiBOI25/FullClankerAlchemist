package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.adapter.in.GameTools.ToolError;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import fullclanker.alchemist.domain.port.out.TagRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

	@Autowired
	private GameTools tools;

	@Autowired
	private ToolExecutionExceptionProcessor exceptionProcessor;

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
	void anExceptionThrownInAToolFailsTheRequestInsteadOfReachingTheModel() {
		ToolExecutionException thrown = new ToolExecutionException(
				callback("list_items").getToolDefinition(), new IllegalStateException("No ChatTurn"));

		assertThatThrownBy(() -> exceptionProcessor.process(thrown))
				.isSameAs(thrown);
	}

	@Test
	void theSixthCallIsRefused() {
		ChatTurn turn = new ChatTurn(PLAYER);
		ToolContext context = new ToolContext(turn.toolContext());
		for (int call = 0; call < 3; call++) {
			assertThat(itemNames(tools.listItems(null, null, context))).isEqualTo(PLAYER_ITEMS);
		}
		for (int call = 0; call < 2; call++) {
			assertThat(recipeResults(tools.getRecipes(null, null, context))).containsExactly("steam");
		}

		assertThat(tools.getRecipes(null, null, context)).isEqualTo(LIMIT);
		assertThat(tools.listItems(null, null, context)).isEqualTo(LIMIT);
		assertThat(turn.toolCalls()).isEqualTo(5);
	}

	@Test
	void aRejectedInputCountsTowardTheLimit() {
		ToolContext context = contextOf(PLAYER);
		for (int call = 0; call < 5; call++) {
			assertThat(tools.listItems("everyone", null, context)).isEqualTo(BAD_SCOPE);
		}

		assertThat(tools.listItems(null, null, context)).isEqualTo(LIMIT);
	}

	// registration, as the chat client sees the tools

	@Test
	void toolsAreRegisteredUnderTheirChatNamesWithoutTheContextParameter() {
		ToolCallback[] callbacks = ToolCallbacks.from(tools);

		assertThat(callbacks)
				.extracting(callback -> callback.getToolDefinition().name())
				.containsExactlyInAnyOrder("list_items", "get_recipes");
		assertThat(callbacks)
				.allSatisfy(callback -> assertThat(callback.getToolDefinition().inputSchema()).doesNotContain("toolContext"));
	}

	@Test
	void theModelsJsonArgumentsReachTheToolAndErrorsComeBackAsJson() {
		assertThat(callback("list_items").call("{\"scope\":\"mine\",\"tags\":[\"hot\"]}", contextOf(PLAYER)))
				.contains("\"name\":\"fire\"", "\"name\":\"steam\"")
				.doesNotContain("\"name\":\"water\"", "\"name\":\"lava\"");
		assertThat(callback("get_recipes").call("{\"item\":\"\"}", contextOf(PLAYER)))
				.contains("\"error\":\"Item must be 1 to 50 characters\"");
	}

	private ToolCallback callback(String name) {
		return Arrays.stream(ToolCallbacks.from(tools))
				.filter(callback -> callback.getToolDefinition().name().equals(name))
				.findFirst()
				.orElseThrow();
	}

	private static ToolContext contextOf(String username) {
		return new ToolContext(new ChatTurn(username).toolContext());
	}

	@SuppressWarnings("unchecked")
	private static List<String> itemNames(Object result) {
		assertThat(result).isInstanceOf(List.class);
		return ((List<ItemDto>) result).stream().map(ItemDto::name).toList();
	}

	@SuppressWarnings("unchecked")
	private static List<String> recipeResults(Object result) {
		assertThat(result).isInstanceOf(List.class);
		return ((List<RecipeDto>) result).stream().map(recipe -> recipe.result().name()).toList();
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

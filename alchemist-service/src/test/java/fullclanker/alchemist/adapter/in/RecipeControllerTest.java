package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.Credentials;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.CreateUser;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@Transactional
class RecipeControllerTest {

	private static final String ADMIN = "boss";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private CreateUser createUser;

	@Autowired
	private ItemRepository items;

	@Autowired
	private RecipeRepository recipes;

	@Autowired
	private UserRepository users;

	@Autowired
	private UserItemRepository userItems;

	@BeforeEach
	void createAdmin() {
		createUser.create(new Credentials(ADMIN, TestPlayer.PASSWORD), Role.ADMIN);
	}

	@Test
	void getRecipesReturnsEmptyListWhenNoRecipesExist() {
		assertThat(mvc.get().uri("/recipes"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	void getRecipesReturnsSavedRecipeWithItsItems() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		Recipe recipe = recipes.saveAndFlush(new Recipe(fire, water, steam));

		var json = assertThat(mvc.get().uri("/recipes")).hasStatusOk().bodyJson();

		json.extractingPath("$[0]").asMap().containsOnlyKeys("id", "itemA", "itemB", "result", "discoveredBy");
		json.extractingPath("$[0].id").isEqualTo(recipe.getId().intValue());
		json.extractingPath("$[0].itemA").asMap().containsOnlyKeys("id", "name", "emoji", "iconUrl", "tags", "discoveredBy");
		json.extractingPath("$[0].itemB").asMap().containsOnlyKeys("id", "name", "emoji", "iconUrl", "tags", "discoveredBy");
		json.extractingPath("$[0].result").asMap().containsOnlyKeys("id", "name", "emoji", "iconUrl", "tags", "discoveredBy");
		json.extractingPath("$[0].itemA.name").isEqualTo("fire");
		json.extractingPath("$[0].itemB.name").isEqualTo("water");
		json.extractingPath("$[0].result.name").isEqualTo("steam");
	}

	@Test
	void recipeNamesItsDiscovererAndEachItemItsOwn() {
		User player = users.findByUsernameIgnoreCase(TestPlayer.USERNAME).orElseThrow();
		User other = users.findByUsernameIgnoreCase(TestPlayer.OTHER_USERNAME).orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item lava = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("lava", "🌋", Set.of(), other));
		Item steam = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of(), player));
		recipes.saveAndFlush(new Recipe(water, lava, steam, other));

		var json = assertThat(mvc.get().uri("/recipes").param("scope", "all")).hasStatusOk().bodyJson();

		json.extractingPath("$[0].discoveredBy").isEqualTo(TestPlayer.OTHER_USERNAME);
		json.extractingPath("$[0].itemA.discoveredBy").isNull();
		json.extractingPath("$[0].itemB.discoveredBy").isEqualTo(TestPlayer.OTHER_USERNAME);
		json.extractingPath("$[0].result.discoveredBy").isEqualTo(TestPlayer.USERNAME);
	}

	@Test
	void recipeFromBeforeDiscoverersWereRecordedHasNoDiscoverer() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(mvc.get().uri("/recipes"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[0].discoveredBy").isNull();
	}

	@Test
	void defaultScopeIsMine() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(mvc.get().uri("/recipes"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
		assertThat(mvc.get().uri("/recipes")
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(TestPlayer.OTHER_USERNAME)))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam");
	}

	@Test
	void scopeMineReturnsRecipesWhoseItemsAreAllMine() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		Item mud = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("mud", "🟤", Set.of()));
		recipes.saveAndFlush(new Recipe(fire, water, steam));
		recipes.saveAndFlush(new Recipe(water, earth, mud));

		assertThat(mvc.get().uri("/recipes").param("scope", "mine"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam");
	}

	@Test
	void scopeAllReturnsEveryRecipeById() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));
		Item mud = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("mud", "🟤", Set.of()));
		recipes.saveAndFlush(new Recipe(water, earth, mud));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(mvc.get().uri("/recipes").param("scope", "ALL"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("mud", "steam");
	}

	@Test
	void unknownScopeReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes").param("scope", "everyone"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void emptyScopeReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes?scope="))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void filterByItemWithScopeAllListsRecipesThatMakeItBeforeRecipesThatUseIt() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		Item cloud = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("cloud", "☁️", Set.of()));
		recipes.saveAndFlush(new Recipe(steam, earth, cloud));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(mvc.get().uri("/recipes").param("scope", "all").param("item", "steam"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam", "cloud");
	}

	@Test
	void filterByItemWithScopeMineKeepsOnlyMyRecipes() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		Item cloud = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("cloud", "☁️", Set.of()));
		recipes.saveAndFlush(new Recipe(steam, earth, cloud));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(mvc.get().uri("/recipes").param("scope", "mine").param("item", "steam"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam");
	}

	@Test
	void filterByItemDefaultsToScopeMine() {
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();
		Item mud = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("mud", "🟤", Set.of()));
		recipes.saveAndFlush(new Recipe(water, earth, mud));

		assertThat(mvc.get().uri("/recipes").param("item", "water"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	void filterByItemIgnoresCaseAndTrims() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(mvc.get().uri("/recipes").param("scope", "mine").param("item", " STEAM "))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam");
		assertThat(mvc.get().uri("/recipes").param("scope", "all").param("item", "Steam"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam");
	}

	@Test
	void recipeWithItemAsInputAndResultIsListedOnceInTheFirstPart() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();
		Item mud = saveItemOwnedBy(TestPlayer.USERNAME, new Item("mud", "🟤", Set.of()));
		Item brick = saveItemOwnedBy(TestPlayer.USERNAME, new Item("brick", "🧱", Set.of()));
		recipes.saveAndFlush(new Recipe(mud, fire, brick));
		recipes.saveAndFlush(new Recipe(mud, earth, mud));
		recipes.saveAndFlush(new Recipe(water, earth, mud));

		assertThat(mvc.get().uri("/recipes").param("scope", "all").param("item", "mud"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("mud", "mud", "brick");
	}

	@Test
	void filterByUnknownItemReturnsEmptyList() {
		assertThat(mvc.get().uri("/recipes").param("scope", "all").param("item", "unknown"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	void filterByItemIDontOwnWithScopeMineReturnsEmptyList() {
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item earth = items.findByNameIgnoreCase("earth").orElseThrow();
		Item mud = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("mud", "🟤", Set.of()));
		recipes.saveAndFlush(new Recipe(water, earth, mud));

		assertThat(mvc.get().uri("/recipes").param("scope", "mine").param("item", "mud"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
		assertThat(mvc.get().uri("/recipes").param("scope", "all").param("item", "mud"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("mud");
	}

	@Test
	void blankItemReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes").param("item", " "))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void emptyItemReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes?item="))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void arrayItemReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes?item[]=fire"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void repeatedItemReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes").param("item", "fire", "water"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void arrayScopeReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes?scope[]=all&item=fire"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void scopeIgnoresSurroundingWhitespace() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(mvc.get().uri("/recipes").param("scope", " all "))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam");
	}

	@Test
	void tooLongItemReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes").param("item", "a".repeat(51)))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void tabOnlyItemReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/recipes").param("item", "\t"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void itemAtMaximumLengthWithSurroundingWhitespaceIsAccepted() {
		assertThat(mvc.get().uri("/recipes").param("item", " " + "a".repeat(50) + " "))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	void itemAtMaximumLengthIsAccepted() {
		assertThat(mvc.get().uri("/recipes").param("item", "a".repeat(50)))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	void adminDeletesOnlyTheRecipe() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		userItems.addIfMissing(users.findByUsernameIgnoreCase(TestPlayer.OTHER_USERNAME).orElseThrow(), steam);
		Recipe recipe = recipes.saveAndFlush(new Recipe(fire, water, steam));

		assertThat(deleteAsAdmin(recipe.getId()))
				.hasStatus(204)
				.body().isEmpty();

		assertThat(mvc.get().uri("/recipes").param("scope", "all"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
		for (String owner : new String[] {TestPlayer.USERNAME, TestPlayer.OTHER_USERNAME}) {
			assertThat(mvc.get().uri("/items").header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(owner)))
					.hasStatusOk()
					.bodyJson()
					.extractingPath("$[*].name").asArray().contains("steam");
		}
	}

	@Test
	void unknownIdReturnsNotFoundProblemDetail() {
		assertThat(deleteAsAdmin(999_999L))
				.hasStatus(404)
				.hasContentType("application/problem+json")
				.bodyJson()
				.extractingPath("$.detail").isEqualTo("Unknown recipe: 999999");
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "0", "-1", "1.5", "99999999999999999999"})
	void badIdReturnsBadRequestProblemDetail(String id) {
		assertThat(mvc.delete().uri("/recipes/" + id)
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(ADMIN)))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void deletingTwiceReturnsNoContentThenNotFound() {
		Recipe recipe = saveFireWaterSteam();

		assertThat(deleteAsAdmin(recipe.getId())).hasStatus(204);
		assertThat(deleteAsAdmin(recipe.getId())).hasStatus(404);
	}

	@Test
	void userCannotDeleteAndRecipeStays() {
		Recipe recipe = saveFireWaterSteam();

		assertThat(mvc.delete().uri("/recipes/{id}", recipe.getId()))
				.hasStatus(403)
				.hasContentType("application/problem+json");
		assertThat(mvc.get().uri("/recipes").param("scope", "all"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].result.name").asArray().containsExactly("steam");
	}

	private MockMvcTester.MockMvcRequestBuilder deleteAsAdmin(Long id) {
		return mvc.delete().uri("/recipes/{id}", id)
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(ADMIN));
	}

	private Recipe saveFireWaterSteam() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = saveItemOwnedBy(TestPlayer.USERNAME, new Item("steam", "🌫️", Set.of()));
		return recipes.saveAndFlush(new Recipe(fire, water, steam));
	}

	private Item saveItemOwnedBy(String username, Item item) {
		Item saved = items.save(item);
		userItems.addIfMissing(users.findByUsernameIgnoreCase(username).orElseThrow(), saved);
		return saved;
	}

}

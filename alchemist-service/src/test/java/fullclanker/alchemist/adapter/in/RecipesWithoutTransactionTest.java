package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import fullclanker.alchemist.domain.port.out.TagRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Recipe reads with no test transaction or open session. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RecipesWithoutTransactionTest {

	@TempDir
	static Path temporaryDirectory;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private GameTools tools;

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

	@Autowired
	private TransactionTemplate transactions;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("recipes.db") + "?foreign_keys=true");
	}

	@BeforeEach
	void saveSteamRecipeOnce() {
		if (items.findByNameIgnoreCase("steam").isPresent()) {
			return;
		}
		transactions.executeWithoutResult(status -> {
			Item steam = items.save(new Item("steam", "🌫️", Set.of(tags.save(new Tag("vapor")))));
			userItems.addIfMissing(users.findByUsernameIgnoreCase(TestPlayer.USERNAME).orElseThrow(), steam);
			recipes.save(new Recipe(items.findByNameIgnoreCase("fire").orElseThrow(),
					items.findByNameIgnoreCase("water").orElseThrow(), steam));
		});
	}

	@Test
	void getRecipesListsTheItemsWithTheirTags() {
		var json = assertThat(mvc.get().uri("/recipes")).hasStatusOk().bodyJson();

		json.extractingPath("$[0].result.name").isEqualTo("steam");
		json.extractingPath("$[0].result.tags").asArray().containsExactly("vapor");
		json.extractingPath("$[0].itemA.tags").asArray().isNotEmpty();
	}

	@Test
	void getRecipesToolListsTheItemsWithTheirTags() {
		ToolContext context = new ToolContext(Map.of(ChatTurn.CONTEXT_KEY, new ChatTurn(TestPlayer.USERNAME)));

		Object result = tools.getRecipes("steam", "all", context);

		assertThat(result).asInstanceOf(InstanceOfAssertFactories.LIST).singleElement()
				.isInstanceOfSatisfying(GameTools.PlayerRecipe.class, found -> {
					assertThat(found.recipe().result().tags()).containsExactly("vapor");
					assertThat(found.recipe().itemA().tags()).isNotEmpty();
				});
	}

}

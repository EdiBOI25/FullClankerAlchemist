package fullclanker.alchemist.domain.port.out;

import jakarta.persistence.EntityManager;
import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.model.UserItem;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class RecipeRepositoryTest {

	@Autowired
	private ItemRepository items;

	@Autowired
	private TagRepository tags;

	@Autowired
	private RecipeRepository recipes;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private UserRepository users;

	@Autowired
	private UserItemRepository userItems;

	@Test
	void ownedRecipesKeepOnlyRecipesWhoseInputsAndResultAreAllOwned() {
		User alice = users.saveAndFlush(new User("alice", "h".repeat(60), Role.USER));
		Item fire = saveItem("fire");
		Item water = saveItem("water");
		Item steam = saveItem("steam");
		Item notOwned = saveItem("not owned");
		owns(alice, fire, water, steam);
		Recipe owned = recipes.saveAndFlush(new Recipe(fire, water, steam));
		recipes.saveAndFlush(new Recipe(notOwned, water, steam));
		recipes.saveAndFlush(new Recipe(fire, notOwned, steam));
		recipes.saveAndFlush(new Recipe(fire, fire, notOwned));
		entityManager.clear();

		assertThat(recipes.findAllOwnedBy("alice"))
				.extracting(Recipe::getId)
				.containsExactly(owned.getId());
	}

	@Test
	void ownedRecipesAreOrderedById() {
		User alice = users.saveAndFlush(new User("alice", "h".repeat(60), Role.USER));
		Item fire = saveItem("fire");
		Item water = saveItem("water");
		owns(alice, fire, water);
		Recipe first = recipes.saveAndFlush(new Recipe(water, water, fire));
		Recipe second = recipes.saveAndFlush(new Recipe(fire, fire, water));
		entityManager.clear();

		assertThat(recipes.findAllOwnedBy("alice"))
				.extracting(Recipe::getId)
				.containsExactly(first.getId(), second.getId());
	}

	@Test
	void recipesInvolvingAnItemListThoseThatMakeItFirstThenThoseThatUseItEachById() {
		Item fire = saveItem("fire");
		Item water = saveItem("water");
		Item steam = saveItem("steam");
		Item cloud = saveItem("cloud");
		Item rain = saveItem("rain");
		Recipe usesFirst = recipes.saveAndFlush(new Recipe(steam, water, cloud));
		Recipe makesFirst = recipes.saveAndFlush(new Recipe(fire, water, steam));
		Recipe usesSecond = recipes.saveAndFlush(new Recipe(steam, steam, rain));
		Recipe makesSecond = recipes.saveAndFlush(new Recipe(fire, fire, steam));
		recipes.saveAndFlush(new Recipe(water, water, rain));
		entityManager.clear();

		assertThat(recipes.findAllInvolving(steam.getId()))
				.extracting(Recipe::getId)
				.containsExactly(makesFirst.getId(), makesSecond.getId(), usesFirst.getId(), usesSecond.getId());
	}

	@Test
	void ownedRecipesInvolvingAnItemKeepOnlyFullyOwnedRecipes() {
		User alice = users.saveAndFlush(new User("alice", "h".repeat(60), Role.USER));
		Item fire = saveItem("fire");
		Item water = saveItem("water");
		Item steam = saveItem("steam");
		Item cloud = saveItem("cloud");
		owns(alice, fire, water, steam);
		Recipe owned = recipes.saveAndFlush(new Recipe(fire, water, steam));
		recipes.saveAndFlush(new Recipe(steam, water, cloud));
		entityManager.clear();

		assertThat(recipes.findAllOwnedByInvolving("alice", steam.getId()))
				.extracting(Recipe::getId)
				.containsExactly(owned.getId());
	}

	@Test
	void ownedRecipesInvolvingAnItemListThoseThatMakeItFirstThenThoseThatUseItEachById() {
		User alice = users.saveAndFlush(new User("alice", "h".repeat(60), Role.USER));
		Item fire = saveItem("fire");
		Item water = saveItem("water");
		Item steam = saveItem("steam");
		Item cloud = saveItem("cloud");
		Item rain = saveItem("rain");
		owns(alice, fire, water, steam, cloud, rain);
		Recipe usesFirst = recipes.saveAndFlush(new Recipe(steam, water, cloud));
		Recipe makesFirst = recipes.saveAndFlush(new Recipe(fire, water, steam));
		Recipe usesSecond = recipes.saveAndFlush(new Recipe(steam, steam, rain));
		Recipe makesSecond = recipes.saveAndFlush(new Recipe(fire, fire, steam));
		entityManager.clear();

		assertThat(recipes.findAllOwnedByInvolving("alice", steam.getId()))
				.extracting(Recipe::getId)
				.containsExactly(makesFirst.getId(), makesSecond.getId(), usesFirst.getId(), usesSecond.getId());
	}

	@Test
	void listingAllRecipesLoadsItemsUsersAndTagsInBatches() {
		saveRecipesWithTagsAndDiscoverers();

		assertThat(statementsToList(() -> recipes.findAllByOrderByIdAsc())).isLessThanOrEqualTo(4);
	}

	@Test
	void listingOwnedRecipesLoadsItemsUsersAndTagsInBatches() {
		saveRecipesWithTagsAndDiscoverers();

		assertThat(statementsToList(() -> recipes.findAllOwnedBy("alice"))).isLessThanOrEqualTo(4);
	}

	@Test
	void listingRecipesInvolvingAnItemLoadsItemsUsersAndTagsInBatches() {
		Item fire = saveRecipesWithTagsAndDiscoverers();

		assertThat(statementsToList(() -> recipes.findAllInvolving(fire.getId()))).isLessThanOrEqualTo(4);
	}

	@Test
	void listingOwnedRecipesInvolvingAnItemLoadsItemsUsersAndTagsInBatches() {
		Item fire = saveRecipesWithTagsAndDiscoverers();

		assertThat(statementsToList(() -> recipes.findAllOwnedByInvolving("alice", fire.getId()))).isLessThanOrEqualTo(4);
	}

	@Test
	void recipeCanBeFoundByIngredientPair() {
		Item fire = saveItem("fire");
		Item water = saveItem("water");
		Item steam = saveItem("steam");
		Recipe recipe = recipes.saveAndFlush(new Recipe(fire, water, steam));
		entityManager.clear();

		assertThat(recipes.findByItemA_IdAndItemB_Id(fire.getId(), water.getId()))
				.get()
				.extracting(Recipe::getId)
				.isEqualTo(recipe.getId());
	}

	@Test
	void reverseIngredientOrderIsStoredInCanonicalOrder() {
		Item first = saveItem("first");
		Item second = saveItem("second");
		Item result = saveItem("result");
		Recipe recipe = new Recipe(second, first, result);

		assertThat(recipe.getItemA().getId()).isEqualTo(first.getId());
		assertThat(recipe.getItemB().getId()).isEqualTo(second.getId());
	}

	@Test
	void duplicateIngredientPairIsRejected() {
		Item first = saveItem("first");
		Item second = saveItem("second");
		Item result = saveItem("result");
		recipes.saveAndFlush(new Recipe(first, second, result));

		assertThatThrownBy(() -> recipes.saveAndFlush(new Recipe(second, first, result)))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("UNIQUE constraint failed: recipe.item_a_id, recipe.item_b_id");
	}

	@Test
	void unorderedIngredientPairInsertedWithSqlFails() {
		Item first = saveItem("first");
		Item second = saveItem("second");
		Item result = saveItem("result");

		assertThatThrownBy(() -> jdbc.update(
				"insert into recipe (item_a_id, item_b_id, result_id) values (?, ?, ?)",
				second.getId(), first.getId(), result.getId()))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("CHECK constraint failed");
	}

	@Test
	void recipeForMissingItemInsertedWithSqlFails() {
		Item first = saveItem("first");
		Item result = saveItem("result");

		assertThatThrownBy(() -> jdbc.update(
				"insert into recipe (item_a_id, item_b_id, result_id) values (?, ?, ?)",
				first.getId(), 999L, result.getId()))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("FOREIGN KEY constraint failed");
	}

	@Test
	void itemCanBeCombinedWithItself() {
		Item item = saveItem("item");
		Recipe recipe = recipes.saveAndFlush(new Recipe(item, item, item));

		assertThat(recipe.getItemA().getId()).isEqualTo(item.getId());
		assertThat(recipe.getItemB().getId()).isEqualTo(item.getId());
		assertThat(recipes.findByItemA_IdAndItemB_Id(item.getId(), item.getId())).isPresent();
	}

	private Item saveItem(String name) {
		return items.saveAndFlush(new Item(name, null, Set.of()));
	}

	private void owns(User user, Item... owned) {
		for (Item item : owned) {
			userItems.saveAndFlush(new UserItem(user, item));
		}
	}

	/** Saves three recipes alice owns; recipe and item discoverers differ. Returns fire. */
	private Item saveRecipesWithTagsAndDiscoverers() {
		User alice = users.saveAndFlush(new User("alice", "h".repeat(60), Role.USER));
		User bob = users.saveAndFlush(new User("bob", "h".repeat(60), Role.USER));
		User carol = users.saveAndFlush(new User("carol", "h".repeat(60), Role.USER));
		User dave = users.saveAndFlush(new User("dave", "h".repeat(60), Role.USER));
		Tag hot = tags.saveAndFlush(new Tag("hot"));
		Tag wet = tags.saveAndFlush(new Tag("wet"));
		Item fire = items.saveAndFlush(new Item("fire", null, Set.of(hot)));
		Item water = items.saveAndFlush(new Item("water", null, Set.of(wet)));
		Item steam = items.saveAndFlush(new Item("steam", null, Set.of(hot, wet), alice));
		Item lava = items.saveAndFlush(new Item("lava", null, Set.of(hot), bob));
		Item obsidian = items.saveAndFlush(new Item("obsidian", null, Set.of(wet), bob));
		Item cloud = items.saveAndFlush(new Item("cloud", null, Set.of(wet), alice));
		owns(alice, fire, water, steam, lava, obsidian, cloud);
		recipes.saveAndFlush(new Recipe(fire, water, steam, carol));
		recipes.saveAndFlush(new Recipe(fire, lava, obsidian, dave));
		recipes.saveAndFlush(new Recipe(steam, water, cloud, carol));
		return fire;
	}

	/** Statements prepared to run the query and map its recipes. */
	private long statementsToList(Supplier<List<Recipe>> query) {
		entityManager.clear();
		Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
		statistics.clear();
		List<RecipeDto> listed = query.get().stream().map(RecipeDto::from).toList();
		assertThat(listed).isNotEmpty();
		return statistics.getPrepareStatementCount();
	}

}
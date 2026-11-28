package fullclanker.alchemist.domain.port.out;

import jakarta.persistence.EntityManager;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.model.UserItem;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
class RecipeRepositoryTest {

	@Autowired
	private ItemRepository items;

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

}
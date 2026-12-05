package fullclanker.alchemist.application;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.exception.RecipeNotFoundException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.DeleteRecipe;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Import(TestPlayer.class)
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class RecipeServiceTest {

	private static final String ADMIN = "boss";

	@Autowired
	private DeleteRecipe deleteRecipe;

	@Autowired
	private ItemRepository items;

	@Autowired
	private RecipeRepository recipes;

	@Autowired
	private UserRepository users;

	@Autowired
	private UserItemRepository userItems;

	@Test
	void deletingRemovesOnlyTheRecipe() {
		User player = users.findByUsernameIgnoreCase(TestPlayer.USERNAME).orElseThrow();
		User other = users.findByUsernameIgnoreCase(TestPlayer.OTHER_USERNAME).orElseThrow();
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = items.saveAndFlush(new Item("steam", "🌫️", Set.of()));
		userItems.addIfMissing(player, steam);
		userItems.addIfMissing(other, steam);
		Recipe recipe = recipes.saveAndFlush(new Recipe(fire, water, steam));

		deleteRecipe.delete(recipe.getId(), ADMIN);
		recipes.flush();

		assertThat(recipes.findById(recipe.getId())).isEmpty();
		assertThat(items.findAllById(List.of(fire.getId(), water.getId(), steam.getId()))).hasSize(3);
		assertThat(userItems.existsByUser_IdAndItem_Id(player.getId(), steam.getId())).isTrue();
		assertThat(userItems.existsByUser_IdAndItem_Id(other.getId(), steam.getId())).isTrue();
	}

	@Test
	void unknownIdIsRejected() {
		assertThatThrownBy(() -> deleteRecipe.delete(999_999, ADMIN))
				.isInstanceOf(RecipeNotFoundException.class)
				.hasMessage("Unknown recipe: 999999");
	}

	@Test
	void deletingTwiceRejectsTheSecond() {
		Recipe recipe = saveFireWaterSteam();

		deleteRecipe.delete(recipe.getId(), ADMIN);

		assertThatThrownBy(() -> deleteRecipe.delete(recipe.getId(), ADMIN))
				.isInstanceOf(RecipeNotFoundException.class)
				.hasMessage("Unknown recipe: " + recipe.getId());
	}

	@Test
	void deletionIsLoggedWithIdPairResultAndAdmin(CapturedOutput output) {
		Recipe recipe = saveFireWaterSteam();

		deleteRecipe.delete(recipe.getId(), ADMIN);

		assertThat(output).contains("Recipe " + recipe.getId() + " (fire + water -> steam) deleted by " + ADMIN);
	}

	private Recipe saveFireWaterSteam() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = items.saveAndFlush(new Item("steam", "🌫️", Set.of()));
		return recipes.saveAndFlush(new Recipe(fire, water, steam));
	}

}

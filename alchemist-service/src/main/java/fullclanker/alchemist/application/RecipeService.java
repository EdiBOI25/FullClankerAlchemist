package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.exception.RecipeNotFoundException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.port.in.DeleteRecipe;
import fullclanker.alchemist.domain.port.in.FindRecipes;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

@Service
public class RecipeService implements FindRecipes, DeleteRecipe {

	private static final Logger log = LoggerFactory.getLogger(RecipeService.class);

	private final RecipeRepository recipes;

	private final ItemRepository items;

	private final TransactionTemplate transactions;

	public RecipeService(RecipeRepository recipes, ItemRepository items, TransactionTemplate transactions) {
		this.recipes = recipes;
		this.items = items;
		this.transactions = transactions;
	}

	@Override
	public List<RecipeDto> findAll(String username, Scope scope) {
		return transactions.execute(status -> toDtos(switch (scope) {
			case MINE -> recipes.findAllOwnedBy(username);
			case ALL -> recipes.findAllByOrderByIdAsc();
		}));
	}

	@Override
	public List<RecipeDto> findByItem(String username, Scope scope, String itemName) {
		Optional<Item> item = items.findByNameIgnoreCase(itemName);
		if (item.isEmpty()) {
			return List.of();
		}
		Long itemId = item.get().getId();
		return transactions.execute(status -> toDtos(switch (scope) {
			case MINE -> recipes.findAllOwnedByInvolving(username, itemId);
			case ALL -> recipes.findAllInvolving(itemId);
		}));
	}

	/** Logs only after the commit, so a failed delete is never reported as done. */
	@Override
	public void delete(long id, String adminUsername) {
		Recipe deleted = transactions.execute(status -> {
			Recipe recipe = recipes.findById(id).orElseThrow(() -> new RecipeNotFoundException(id));
			recipes.delete(recipe);
			return recipe;
		});
		log.info("Recipe {} ({} + {} -> {}) deleted by {}", id,
				deleted.getItemA().getName(), deleted.getItemB().getName(), deleted.getResult().getName(), adminUsername);
	}

	private static List<RecipeDto> toDtos(List<Recipe> found) {
		return found.stream()
				.map(RecipeDto::from)
				.toList();
	}

}

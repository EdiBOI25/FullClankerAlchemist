package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.port.in.FindRecipes;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class RecipeService implements FindRecipes {

	private final RecipeRepository recipes;

	private final ItemRepository items;

	public RecipeService(RecipeRepository recipes, ItemRepository items) {
		this.recipes = recipes;
		this.items = items;
	}

	@Override
	public List<RecipeDto> findAll(String username, Scope scope) {
		List<Recipe> found = switch (scope) {
			case MINE -> recipes.findAllOwnedBy(username);
			case ALL -> recipes.findAllByOrderByIdAsc();
		};
		return toDtos(found);
	}

	@Override
	public List<RecipeDto> findByItem(String username, Scope scope, String itemName) {
		Optional<Item> item = items.findByNameIgnoreCase(itemName);
		if (item.isEmpty()) {
			return List.of();
		}
		Long itemId = item.get().getId();
		List<Recipe> found = switch (scope) {
			case MINE -> recipes.findAllOwnedByInvolving(username, itemId);
			case ALL -> recipes.findAllInvolving(itemId);
		};
		return toDtos(found);
	}

	private static List<RecipeDto> toDtos(List<Recipe> found) {
		return found.stream()
				.map(RecipeDto::from)
				.toList();
	}

}

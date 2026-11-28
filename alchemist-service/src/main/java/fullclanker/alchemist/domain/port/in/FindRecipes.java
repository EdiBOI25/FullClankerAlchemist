package fullclanker.alchemist.domain.port.in;

import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.dto.Scope;

import java.util.List;

/** {@code username} is always the logged-in user; it picks the collection for {@link Scope#MINE} and is ignored for {@link Scope#ALL}. */
public interface FindRecipes {

	/** The recipes whose two inputs and result are all in the user's collection ({@link Scope#MINE}) or every recipe ({@link Scope#ALL}), by id. */
	List<RecipeDto> findAll(String username, Scope scope);

	/** The recipes in the scope that make the item (first) or use it, matching its name ignoring case; an unknown item gives an empty list. */
	List<RecipeDto> findByItem(String username, Scope scope, String itemName);

}

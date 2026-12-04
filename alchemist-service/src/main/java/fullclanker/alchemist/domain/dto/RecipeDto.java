package fullclanker.alchemist.domain.dto;

import fullclanker.alchemist.domain.model.Recipe;

/** {@code discoveredBy}: the username of the user who first tried the pair, as stored; null for recipes from before it was recorded. */
public record RecipeDto(Long id, ItemDto itemA, ItemDto itemB, ItemDto result, String discoveredBy) {

	public static RecipeDto from(Recipe recipe) {
		return new RecipeDto(
				recipe.getId(),
				ItemDto.from(recipe.getItemA()),
				ItemDto.from(recipe.getItemB()),
				ItemDto.from(recipe.getResult()),
				recipe.getDiscoveredBy() == null ? null : recipe.getDiscoveredBy().getUsername());
	}

}

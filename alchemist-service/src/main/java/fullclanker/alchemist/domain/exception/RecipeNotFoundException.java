package fullclanker.alchemist.domain.exception;

public class RecipeNotFoundException extends RuntimeException {

	public RecipeNotFoundException(long id) {
		super("Unknown recipe: %d".formatted(id));
	}

}

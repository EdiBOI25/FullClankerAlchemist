package fullclanker.alchemist.domain.port.in;

/** Deletes only the recipe; its items stay in every collection, so the next try of the pair asks the AI again. */
public interface DeleteRecipe {

	void delete(long id, String adminUsername);

}

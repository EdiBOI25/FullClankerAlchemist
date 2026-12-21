package fullclanker.alchemist.domain.port.in;

import fullclanker.alchemist.domain.dto.ItemSearchResult;
import fullclanker.alchemist.domain.dto.Scope;

import java.util.List;

/** {@code username} is always the logged-in user; it picks the collection for {@link Scope#MINE} and is ignored for {@link Scope#ALL}. */
public interface SearchItems {

	/**
	 * The items in the scope closest in meaning to the query, best first, at most 5, each at or above the minimum score.
	 *
	 * @throws fullclanker.alchemist.domain.exception.ItemSearchUnavailableException if Qdrant or Ollama fails
	 */
	List<ItemSearchResult> search(String username, Scope scope, String query);

}

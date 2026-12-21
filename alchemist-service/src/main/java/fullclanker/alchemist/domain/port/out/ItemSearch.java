package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemMatch;

import java.util.Collection;
import java.util.List;
import java.util.OptionalLong;

/** The vector index of items; every method throws ItemSearchUnavailableException on failure. */
public interface ItemSearch {

	/** Indexes the items, replacing any already indexed. */
	void add(List<ItemDto> items);

	/** The number of indexed items; empty when the index is missing. */
	OptionalLong count();

	/** Drops the index if present and creates it empty. */
	void recreate();

	/** Embeds a probe text; fails on a model error or wrong size. */
	void checkEmbeddings();

	/**
	 * The indexed items closest to the text, best first, at most {@code limit}, each at or above the minimum score.
	 *
	 * @param onlyIds    search only these items; null means every item, empty means no results
	 * @param excludeIds never return these items; never null, empty means none excluded
	 */
	List<ItemMatch> search(String text, Collection<Long> onlyIds, Collection<Long> excludeIds, int limit);

}

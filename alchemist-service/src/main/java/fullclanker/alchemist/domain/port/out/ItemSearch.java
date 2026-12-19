package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.dto.ItemDto;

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

}

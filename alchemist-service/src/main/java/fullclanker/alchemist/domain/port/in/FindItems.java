package fullclanker.alchemist.domain.port.in;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.Scope;

import java.util.Collection;
import java.util.List;

/** {@code username} is always the logged-in user; it picks the collection for {@link Scope#MINE} and is ignored for {@link Scope#ALL}. */
public interface FindItems {

	/** The user's collection ({@link Scope#MINE}) or every item ({@link Scope#ALL}), in discovery order. */
	List<ItemDto> findAll(String username, Scope scope);

	/** The items in the scope that have every tag. */
	List<ItemDto> findByTags(String username, Scope scope, Collection<String> tags);

}

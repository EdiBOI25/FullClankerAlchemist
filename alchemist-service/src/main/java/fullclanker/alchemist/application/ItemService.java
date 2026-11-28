package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.port.in.FindItems;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

@Service
public class ItemService implements FindItems {

	private final ItemRepository items;

	public ItemService(ItemRepository items) {
		this.items = items;
	}

	@Override
	public List<ItemDto> findAll(String username, Scope scope) {
		List<Item> found = switch (scope) {
			case MINE -> items.findAllOwnedBy(username);
			case ALL -> items.findAllByOrderByIdAsc();
		};
		return found.stream()
				.map(ItemDto::from)
				.toList();
	}

	@Override
	public List<ItemDto> findByTags(String username, Scope scope, Collection<String> tags) {
		List<String> wanted = tags.stream()
				.map(tag -> tag.toLowerCase(Locale.ROOT))
				.toList();
		// Shortcut: filters every item in memory; move to a JPQL query if the collection grows large
		return findAll(username, scope).stream()
				.filter(item -> item.tags().containsAll(wanted))
				.toList();
	}

}

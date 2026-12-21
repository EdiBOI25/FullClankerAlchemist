package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.dto.ItemSearchResult;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.port.in.SearchItems;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ItemSearchService implements SearchItems {

	private static final Logger log = LoggerFactory.getLogger(ItemSearchService.class);
	private static final int LIMIT = 5;

	private final ItemRepository items;
	private final ItemSearch itemSearch;

	public ItemSearchService(ItemRepository items, ItemSearch itemSearch) {
		this.items = items;
		this.itemSearch = itemSearch;
	}

	@Override
	public List<ItemSearchResult> search(String username, Scope scope, String query) {
		long start = System.nanoTime();
		List<ItemSearchResult> results = find(username, scope, query);
		log.info("Item search: user={} scope={} hits={} (duration={} ms)", username, scope, results.size(),
				TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
		return results;
	}

	private List<ItemSearchResult> find(String username, Scope scope, String query) {
		List<Long> onlyIds = null;
		if (scope == Scope.MINE) {
			onlyIds = items.findIdsOwnedBy(username);
			if (onlyIds.isEmpty()) {
				return List.of();
			}
		}
		List<ItemMatch> matches = itemSearch.search(query, onlyIds, List.of(), LIMIT);
		if (matches.isEmpty()) {
			return List.of();
		}
		Map<Long, Item> found = items.findAllByIdIn(matches.stream().map(ItemMatch::itemId).toList()).stream()
				.collect(Collectors.toMap(Item::getId, Function.identity()));
		return matches.stream()
				.filter(match -> found.containsKey(match.itemId()))
				.map(match -> ItemSearchResult.of(ItemDto.from(found.get(match.itemId())), match.score()))
				.toList();
	}

}

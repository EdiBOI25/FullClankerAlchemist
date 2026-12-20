package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.port.in.SyncItemIndex;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;

@Service
public class ItemIndexService implements SyncItemIndex {

	private static final Logger log = LoggerFactory.getLogger(ItemIndexService.class);
	private static final int BATCH_SIZE = 100;

	private final ItemRepository items;
	private final ItemSearch itemSearch;

	public ItemIndexService(ItemRepository items, ItemSearch itemSearch) {
		this.items = items;
		this.itemSearch = itemSearch;
	}

	@Override
	public void sync() {
		long start = System.nanoTime();
		try {
			long stored = items.count();
			OptionalLong indexed = itemSearch.count();
			if (indexed.isPresent() && indexed.getAsLong() == stored) {
				return;
			}
			List<ItemDto> all = items.findAllByOrderByIdAsc().stream()
					.map(ItemDto::from)
					.toList();
			try {
				itemSearch.checkEmbeddings();
			} catch (ItemSearchUnavailableException e) {
				log.warn("Item index rebuild skipped: {}", e.getMessage());
				return;
			}
			itemSearch.recreate();
			for (int from = 0; from < all.size(); from += BATCH_SIZE) {
				itemSearch.add(all.subList(from, Math.min(from + BATCH_SIZE, all.size())));
			}
			log.info("Item index rebuilt: {} items (duration={} ms)", all.size(),
					TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
		} catch (ItemSearchUnavailableException e) {
			log.warn("Item index sync failed: {}", e.getMessage());
		} catch (RuntimeException e) {
			log.warn("Item index sync failed: {}", e.getMessage(), e);
		}
	}

}

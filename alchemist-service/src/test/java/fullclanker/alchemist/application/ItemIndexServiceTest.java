package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.port.in.SyncItemIndex;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ItemIndexServiceTest {

	private final ItemRepository items = mock(ItemRepository.class);
	private final ItemSearch itemSearch = mock(ItemSearch.class);
	private final SyncItemIndex sync = new ItemIndexService(items, itemSearch);

	@Test
	void equalCountsChangeNothing() {
		when(items.count()).thenReturn(4L);
		when(itemSearch.count()).thenReturn(OptionalLong.of(4));

		sync.sync();

		verify(items, never()).findAllByOrderByIdAsc();
		verify(itemSearch, never()).checkEmbeddings();
		verify(itemSearch, never()).recreate();
		verify(itemSearch, never()).add(any());
	}

	@Test
	void missingCollectionIsRebuilt() {
		storedItems(4);
		when(itemSearch.count()).thenReturn(OptionalLong.empty());

		sync.sync();

		InOrder order = inOrder(itemSearch);
		order.verify(itemSearch).checkEmbeddings();
		order.verify(itemSearch).recreate();
		assertThat(addedBatches()).containsExactly(List.of(1L, 2L, 3L, 4L));
	}

	@ParameterizedTest
	@ValueSource(longs = {3, 5})
	void countMismatchIsRebuilt(long indexed) {
		storedItems(4);
		when(itemSearch.count()).thenReturn(OptionalLong.of(indexed));

		sync.sync();

		verify(itemSearch).recreate();
		assertThat(addedBatches()).containsExactly(List.of(1L, 2L, 3L, 4L));
	}

	@Test
	void itemsAreAddedInBatchesOf100InIdOrder() {
		storedItems(250);
		when(itemSearch.count()).thenReturn(OptionalLong.empty());

		sync.sync();

		List<List<Long>> batches = addedBatches();
		assertThat(batches).extracting(List::size).containsExactly(100, 100, 50);
		assertThat(batches.stream().flatMap(List::stream))
				.containsExactlyElementsOf(LongStream.rangeClosed(1, 250).boxed().toList());
	}

	@Test
	void failedDbReadLeavesTheIndexAlone(CapturedOutput output) {
		when(items.count()).thenReturn(4L);
		when(items.findAllByOrderByIdAsc()).thenThrow(new DataAccessResourceFailureException("database is locked"));
		when(itemSearch.count()).thenReturn(OptionalLong.empty());

		sync.sync();

		verify(itemSearch, never()).checkEmbeddings();
		verify(itemSearch, never()).recreate();
		verify(itemSearch, never()).add(any());
		assertWarn(output, "Item index sync failed: database is locked");
		assertThat(output).as("unexpected failures carry their stack trace")
				.contains(DataAccessResourceFailureException.class.getName());
	}

	@Test
	void failedEmbeddingsKeepTheOldCollection(CapturedOutput output) {
		storedItems(4);
		when(itemSearch.count()).thenReturn(OptionalLong.of(3));
		doThrow(new ItemSearchUnavailableException("Embedding model returns 768 dimensions, the collection expects 384"))
				.when(itemSearch).checkEmbeddings();

		sync.sync();

		verify(itemSearch, never()).recreate();
		verify(itemSearch, never()).add(any());
		assertWarn(output, "Item index rebuild skipped: Embedding model returns 768 dimensions, the collection expects 384");
		assertThat(output).doesNotContain("Item index sync failed");
	}

	@ParameterizedTest
	@ValueSource(strings = {"count", "recreate", "add"})
	void qdrantDownIsLoggedNotThrown(String failingCall, CapturedOutput output) {
		storedItems(4);
		ItemSearchUnavailableException down = new ItemSearchUnavailableException("Qdrant or Ollama failed: UNAVAILABLE");
		when(itemSearch.count()).thenReturn(OptionalLong.empty());
		switch (failingCall) {
			case "count" -> when(itemSearch.count()).thenThrow(down);
			case "recreate" -> doThrow(down).when(itemSearch).recreate();
			default -> doThrow(down).when(itemSearch).add(any());
		}

		assertThatCode(sync::sync).doesNotThrowAnyException();

		assertWarn(output, "Item index sync failed: Qdrant or Ollama failed: UNAVAILABLE");
		assertThat(output).doesNotContain("Item index rebuilt")
				.as("the qdrant client already logs the stack trace")
				.doesNotContain(ItemSearchUnavailableException.class.getName());
	}

	@Test
	void rebuildIsLoggedWithCountAndDuration(CapturedOutput output) {
		storedItems(4);
		when(itemSearch.count()).thenReturn(OptionalLong.empty());

		sync.sync();

		assertThat(output.getAll().lines())
				.anyMatch(line -> line.contains("INFO") && line.matches(".*Item index rebuilt: 4 items \\(duration=\\d+ ms\\)$"));
	}

	/** Stubs the DB with items 1..count, each tagged "hot". */
	private void storedItems(int count) {
		List<Item> stored = LongStream.rangeClosed(1, count)
				.mapToObj(id -> {
					Item item = new Item("item" + id, null, Set.of(new Tag("hot")));
					ReflectionTestUtils.setField(item, "id", id);
					return item;
				})
				.toList();
		when(items.count()).thenReturn((long) count);
		when(items.findAllByOrderByIdAsc()).thenReturn(stored);
	}

	/** The item ids of each add call, in call order. */
	private List<List<Long>> addedBatches() {
		@SuppressWarnings("unchecked")
		ArgumentCaptor<List<ItemDto>> batches = ArgumentCaptor.forClass(List.class);
		verify(itemSearch, atLeastOnce()).add(batches.capture());
		return batches.getAllValues().stream()
				.map(batch -> batch.stream().map(ItemDto::id).toList())
				.toList();
	}

	private static void assertWarn(CapturedOutput output, String message) {
		assertThat(output.getAll().lines()).anyMatch(line -> line.contains("WARN") && line.contains(message));
	}

}

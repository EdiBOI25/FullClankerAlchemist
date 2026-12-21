package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.dto.ItemSearchResult;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.port.in.SearchItems;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ItemSearchServiceTest {

	private static final String QUERY = "something hot";

	private final ItemRepository items = mock(ItemRepository.class);
	private final ItemSearch itemSearch = mock(ItemSearch.class);
	private final SearchItems search = new ItemSearchService(items, itemSearch);

	private final Item fire = item(1, "fire", "🔥", "hot");
	private final Item lava = item(5, "Lava", "🌋", "hot", "molten");
	private final Item steam = item(7, "Steam", "🌫️", "hot", "wet");

	@Test
	void scopeAllSearchesEveryItemForTheBestFive() {
		when(itemSearch.search(QUERY, null, List.of(), 5)).thenReturn(List.of(new ItemMatch(5L, 0.92)));
		when(items.findAllByIdIn(List.of(5L))).thenReturn(List.of(lava));

		List<ItemSearchResult> results = search.search("player", Scope.ALL, QUERY);

		assertThat(results).containsExactly(
				new ItemSearchResult(5L, "Lava", "🌋", null, List.of("hot", "molten"), null, 0.92));
		verify(items, never()).findIdsOwnedBy(any());
	}

	@Test
	void scopeMineSearchesOnlyTheOwnedItems() {
		when(items.findIdsOwnedBy("player")).thenReturn(List.of(1L, 7L));
		when(itemSearch.search(QUERY, List.of(1L, 7L), List.of(), 5))
				.thenReturn(List.of(new ItemMatch(1L, 0.81), new ItemMatch(7L, 0.64)));
		when(items.findAllByIdIn(List.of(1L, 7L))).thenReturn(List.of(fire, steam));

		assertThat(search.search("player", Scope.MINE, QUERY))
				.extracting(ItemSearchResult::name, ItemSearchResult::score)
				.containsExactly(tuple("fire", 0.81), tuple("Steam", 0.64));
	}

	@Test
	void emptyCollectionReturnsNothingWithoutSearching() {
		when(items.findIdsOwnedBy("player")).thenReturn(List.of());

		assertThat(search.search("player", Scope.MINE, QUERY)).isEmpty();

		verify(itemSearch, never()).search(anyString(), any(), any(), anyInt());
	}

	@Test
	void noMatchesReturnNothingWithoutLoadingItems() {
		when(itemSearch.search(QUERY, null, List.of(), 5)).thenReturn(List.of());

		assertThat(search.search("player", Scope.ALL, QUERY)).isEmpty();

		verify(items, never()).findAllByIdIn(any());
	}

	@Test
	void matchesKeepTheIndexOrderAndSkipItemsMissingFromTheDb() {
		when(itemSearch.search(QUERY, null, List.of(), 5)).thenReturn(List.of(
				new ItemMatch(7L, 0.9), new ItemMatch(99L, 0.85), new ItemMatch(5L, 0.8), new ItemMatch(1L, 0.7)));
		when(items.findAllByIdIn(List.of(7L, 99L, 5L, 1L))).thenReturn(List.of(fire, lava, steam));

		assertThat(search.search("player", Scope.ALL, QUERY))
				.extracting(ItemSearchResult::name).containsExactly("Steam", "Lava", "fire");
	}

	@Test
	void searchIsLoggedWithUserScopeHitsAndDurationButNotTheQuery(CapturedOutput output) {
		when(items.findIdsOwnedBy("player")).thenReturn(List.of(1L, 7L));
		when(itemSearch.search(QUERY, List.of(1L, 7L), List.of(), 5))
				.thenReturn(List.of(new ItemMatch(1L, 0.81), new ItemMatch(7L, 0.64)));
		when(items.findAllByIdIn(List.of(1L, 7L))).thenReturn(List.of(fire, steam));

		search.search("player", Scope.MINE, QUERY);

		assertThat(output.getAll().lines()).anyMatch(line -> line.contains("INFO")
				&& line.matches(".*Item search: user=player scope=MINE hits=2 \\(duration=\\d+ ms\\)$"));
		assertThat(output).doesNotContain(QUERY);
	}

	@Test
	void unavailableIndexIsThrownWithoutTheInfoLine(CapturedOutput output) {
		when(itemSearch.search(QUERY, null, List.of(), 5))
				.thenThrow(new ItemSearchUnavailableException("Qdrant or Ollama failed: UNAVAILABLE"));

		assertThatThrownBy(() -> search.search("player", Scope.ALL, QUERY))
				.isInstanceOf(ItemSearchUnavailableException.class);
		assertThat(output).doesNotContain("Item search:");
	}

	private static Item item(long id, String name, String emoji, String... tags) {
		Item item = new Item(name, emoji, Set.copyOf(Arrays.stream(tags).map(Tag::new).toList()));
		ReflectionTestUtils.setField(item, "id", id);
		return item;
	}

}

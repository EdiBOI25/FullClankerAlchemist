package fullclanker.alchemist.application;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Not transactional, like a real combine, so a lazy tag load would fail; each test combines its own pair. */
@SpringBootTest(properties = "search.similar-min-score=0.44")
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class CombineSimilarItemsTest {

	private static final String PLAYER = TestPlayer.USERNAME;

	@Autowired
	private CombineItems combine;

	@Autowired
	private ItemRepository items;

	@MockitoBean
	private ItemGenerator generator;

	@MockitoBean
	private ItemSearch itemSearch;

	@Test
	void similarNamesAreSentBestFirstWithoutTheInputs() {
		Long fire = idOf("fire");
		Long water = idOf("water");
		Long geyser = save("Geyser", "⛲");
		Long hotSpring = save("Hot Spring", "♨️");
		when(itemSearch.search("fire: hot; water: fluid", null, List.of(fire, water), 5))
				.thenReturn(List.of(new ItemMatch(hotSpring, 0.61), new ItemMatch(geyser, 0.52)));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));

		combine.combine(PLAYER, "water", "fire");

		verify(itemSearch).search("fire: hot; water: fluid", null, List.of(fire, water), 5);
		verify(generator).generate("fire", "water", List.of("Hot Spring", "Geyser"));
	}

	@Test
	void matchesBelowTheSimilarMinScoreAreNotSent() {
		Long swamp = save("Swamp", "🐊");
		Long rain = save("Rain", "🌧️");
		when(itemSearch.search(any(), any(), any(), anyInt()))
				.thenReturn(List.of(new ItemMatch(swamp, 0.44), new ItemMatch(rain, 0.4399)));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Mud", "🟤", List.of("solid", "wet")));

		combine.combine(PLAYER, "water", "earth");

		verify(generator).generate("water", "earth", List.of("Swamp"));
	}

	@Test
	void matchesNoLongerInTheDatabaseAreSkipped() {
		Long volcano = save("Volcano", "🌋");
		when(itemSearch.search(any(), any(), any(), anyInt()))
				.thenReturn(List.of(new ItemMatch(9999L, 0.7), new ItemMatch(volcano, 0.6)));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Lava", "🌋", List.of("hot", "molten")));

		combine.combine(PLAYER, "fire", "earth");

		verify(generator).generate("fire", "earth", List.of("Volcano"));
	}

	@Test
	void searchDownStillCombinesWithoutSimilarItems(CapturedOutput output) {
		when(itemSearch.search(any(), any(), any(), anyInt()))
				.thenThrow(new ItemSearchUnavailableException("Qdrant or Ollama failed: UNAVAILABLE"));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Smoke", "🌫️", List.of("gas")));

		CombineResult result = combine.combine(PLAYER, "fire", "air");

		assertThat(result.item().name()).isEqualTo("Smoke");
		assertThat(result.firstDiscovery()).isTrue();
		verify(generator).generate("fire", "air", List.of());
		assertThat(output.getAll().lines().filter(line -> line.contains("Similar items skipped")))
				.singleElement()
				.satisfies(line -> assertThat(line)
						.contains("WARN")
						.contains("Similar items skipped for fire + air: Qdrant or Ollama failed: UNAVAILABLE"));
		assertThat(output.getAll())
				.as("reason: an unavailable store is expected, so no stack trace")
				.doesNotContain(ItemSearchUnavailableException.class.getName());
	}

	@Test
	void knownPairDoesNotSearch() {
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Mist", "🌁", List.of("fluid", "gas")));
		combine.combine(PLAYER, "water", "air");

		CombineResult again = combine.combine(TestPlayer.OTHER_USERNAME, "air", "water");

		assertThat(again.item().name()).isEqualTo("Mist");
		verify(itemSearch, times(1).description("only the first combine of the pair searches"))
				.search(any(), any(), any(), anyInt());
	}

	@Test
	void itemCombinedWithItselfSearchesWithBothInputs() {
		Long water = idOf("water");
		Long pond = save("Pond", "🦆");
		when(itemSearch.search("water: fluid; water: fluid", null, List.of(water, water), 5))
				.thenReturn(List.of(new ItemMatch(pond, 0.55)));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Lake", "🏞️", List.of("fluid")));

		combine.combine(PLAYER, "water", "water");

		verify(generator).generate("water", "water", List.of("Pond"));
	}

	private Long idOf(String name) {
		return items.findByNameIgnoreCase(name).orElseThrow().getId();
	}

	private Long save(String name, String emoji) {
		return items.save(new Item(name, emoji, Set.of())).getId();
	}

}

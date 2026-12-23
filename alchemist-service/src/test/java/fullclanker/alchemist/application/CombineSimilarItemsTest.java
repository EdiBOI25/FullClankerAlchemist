package fullclanker.alchemist.application;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.in.DeleteRecipe;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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

	@Autowired
	private RecipeRepository recipes;

	@Autowired
	private DeleteRecipe deleteRecipe;

	@MockitoBean
	private ItemGenerator generator;

	@MockitoBean
	private ItemSearch itemSearch;

	private final ArgumentCaptor<Collection<Long>> excludedIds = ArgumentCaptor.captor();

	@Test
	void similarNamesAreSentBestFirstWithoutTheInputs() {
		Long fire = idOf("fire");
		Long water = idOf("water");
		Long geyser = save("Geyser", "⛲");
		Long hotSpring = save("Hot Spring", "♨️");
		searchRanks(new ItemMatch(hotSpring, 0.61), new ItemMatch(geyser, 0.52));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));

		combine.combine(PLAYER, "water", "fire");

		verify(itemSearch).search(eq("fire: hot; water: fluid"), isNull(), excludedIds.capture(), eq(5));
		assertThat(excludedIds.getValue()).startsWith(fire, water);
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
	void resultsOfDeletedRecipesAreNotOfferedAndTakeNoPlaceFromOthers() {
		when(generator.generate(any(), any(), any()))
				.thenReturn(new GeneratedItem("Toaster", "🍞", List.of("metal")))
				.thenReturn(new GeneratedItem("Dust", "🌫️", List.of("dry")));
		Long toaster = combine.combine(PLAYER, "earth", "air").item().id();
		searchRanks(new ItemMatch(toaster, 0.7),
				new ItemMatch(saveWithoutRecipe("Trombone", "🎺"), 0.69),
				new ItemMatch(saveWithoutRecipe("Umbrella", "☂️"), 0.68),
				new ItemMatch(saveWithoutRecipe("Keyboard", "⌨️"), 0.67),
				new ItemMatch(saveWithoutRecipe("Sock", "🧦"), 0.66),
				new ItemMatch(save("Sandstorm", "🏜️"), 0.6));
		deleteRecipe.delete(recipes.findByItemA_IdAndItemB_Id(idOf("earth"), idOf("air")).orElseThrow().getId(), "admin");

		CombineResult again = combine.combine(PLAYER, "earth", "air");

		assertThat(again.item().name()).isEqualTo("Dust");
		verify(generator).generate("earth", "air", List.of("Sandstorm"));
	}

	@Test
	void baseItemIsOfferedThoughNoRecipeMakesIt() {
		searchRanks(new ItemMatch(idOf("fire"), 0.5));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Wind", "🌬️", List.of("gas")));

		combine.combine(PLAYER, "air", "air");

		verify(generator).generate("air", "air", List.of("fire"));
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
		searchRanks(new ItemMatch(pond, 0.55));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Lake", "🏞️", List.of("fluid")));

		combine.combine(PLAYER, "water", "water");

		verify(itemSearch).search(eq("water: fluid; water: fluid"), isNull(), excludedIds.capture(), eq(5));
		assertThat(excludedIds.getValue()).startsWith(water, water);
		verify(generator).generate("water", "water", List.of("Pond"));
	}

	/** The search finds these, best first, minus the excluded ones and cut to its limit. */
	private void searchRanks(ItemMatch... ranking) {
		when(itemSearch.search(any(), any(), any(), anyInt())).thenAnswer(call -> {
			Collection<Long> excluded = call.getArgument(2);
			int limit = call.getArgument(3);
			return Stream.of(ranking).filter(match -> !excluded.contains(match.itemId())).limit(limit).toList();
		});
	}

	private Long idOf(String name) {
		return items.findByNameIgnoreCase(name).orElseThrow().getId();
	}

	/** Saves the item with a recipe that makes it. */
	private Long save(String name, String emoji) {
		Item item = items.save(new Item(name, emoji, Set.of()));
		recipes.save(new Recipe(item, item, item));
		return item.getId();
	}

	private Long saveWithoutRecipe(String name, String emoji) {
		return items.save(new Item(name, emoji, Set.of())).getId();
	}

}

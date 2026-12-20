package fullclanker.alchemist.application;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class CombineIndexTest {

	private static final String PLAYER = TestPlayer.USERNAME;
	private static final String OTHER = TestPlayer.OTHER_USERNAME;

	@Autowired
	private CombineItems combine;

	@Autowired
	private ItemRepository items;

	@Autowired
	private RecipeRepository recipes;

	@Autowired
	private UserRepository users;

	@MockitoBean
	private ItemGenerator generator;

	@MockitoBean
	private ItemSearch itemSearch;

	@Test
	void newItemIsIndexedOnce() {
		when(generator.generate(any(), any())).thenReturn(new GeneratedItem("Steam", "💨", List.of("hot", "gas")));

		combine.combine(PLAYER, "fire", "water");

		Long steamId = items.findByNameIgnoreCase("steam").orElseThrow().getId();
		assertThat(indexedBatches())
				.singleElement()
				.satisfies(batch -> assertThat(batch)
						.extracting(ItemDto::id, ItemDto::name, ItemDto::tags)
						.containsExactly(tuple(steamId, "Steam", List.of("gas", "hot"))));
	}

	@Test
	void reusedItemIsNotIndexed() {
		when(generator.generate(any(), any())).thenReturn(new GeneratedItem("water", "💧", List.of("fluid")));

		combine.combine(PLAYER, "fire", "earth");

		assertThat(indexedBatches()).isEmpty();
	}

	@Test
	void knownRecipeIsNotIndexedAgain() {
		when(generator.generate(any(), any())).thenReturn(new GeneratedItem("Mud", "🟤", List.of("solid")));
		combine.combine(PLAYER, "water", "earth");

		combine.combine(OTHER, "earth", "water");

		assertThat(indexedBatches())
				.as("reason: only the first combine of the pair created Mud")
				.singleElement()
				.satisfies(batch -> assertThat(batch).extracting(ItemDto::name).containsExactly("Mud"));
	}

	@Test
	void pairSavedMeanwhileByAnotherRequestIsNotIndexed() {
		when(generator.generate(any(), any())).thenAnswer(call -> {
			saveRecipeByOther("earth", "air", "Dust");
			return new GeneratedItem("Sand", "🏖️", List.of("solid"));
		});

		combine.combine(PLAYER, "earth", "air");

		assertThat(indexedBatches())
				.as("reason: another request created Dust while the AI ran, so this combine only found its recipe")
				.isEmpty();
	}

	@Test
	void failedIndexingStillReturnsTheNewItem(CapturedOutput output) {
		when(generator.generate(any(), any())).thenReturn(new GeneratedItem("Smoke", "🌫️", List.of("gas")));
		doThrow(new ItemSearchUnavailableException("Qdrant or Ollama failed: UNAVAILABLE"))
				.when(itemSearch).add(any());

		CombineResult result = combine.combine(PLAYER, "fire", "air");

		assertThat(result.item().name()).isEqualTo("Smoke");
		assertThat(result.firstDiscovery()).isTrue();
		assertThat(result.newForUser()).isTrue();
		assertThat(items.findByNameIgnoreCase("smoke")).isPresent();
		assertThat(output.getAll().lines())
				.anySatisfy(line -> assertThat(line)
						.contains("WARN")
						.contains("New item Smoke not indexed: Qdrant or Ollama failed: UNAVAILABLE"));
		assertThat(output.getAll())
				.as("reason: an unavailable store is expected, so no stack trace")
				.doesNotContain(ItemSearchUnavailableException.class.getName());
	}

	@Test
	void indexingRunsAfterTheTransactionEnds() {
		when(generator.generate(any(), any())).thenReturn(new GeneratedItem("Mist", "🌁", List.of("fluid")));
		List<Boolean> transactionActive = new ArrayList<>();
		doAnswer(call -> transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive()))
				.when(itemSearch).add(any());

		combine.combine(PLAYER, "water", "air");

		assertThat(transactionActive)
				.as("reason: a slow or failing index call must not hold the SQLite write lock (ADR-0012)")
				.containsExactly(false);
	}

	/** Saves {@code nameA + nameB = result} as the other player's discovery. */
	private void saveRecipeByOther(String nameA, String nameB, String result) {
		User other = users.findByUsernameIgnoreCase(OTHER).orElseThrow();
		Item a = items.findByNameIgnoreCase(nameA).orElseThrow();
		Item b = items.findByNameIgnoreCase(nameB).orElseThrow();
		Item created = items.save(new Item(result, "🌪️", Set.of(), other));
		recipes.save(a.getId() <= b.getId() ? new Recipe(a, b, created, other) : new Recipe(b, a, created, other));
	}

	/** Every list passed to {@code ItemSearch.add}, in call order. */
	@SuppressWarnings("unchecked")
	private List<List<ItemDto>> indexedBatches() {
		ArgumentCaptor<List<ItemDto>> batches = ArgumentCaptor.forClass(List.class);
		verify(itemSearch, atLeast(0)).add(batches.capture());
		return batches.getAllValues();
	}

}

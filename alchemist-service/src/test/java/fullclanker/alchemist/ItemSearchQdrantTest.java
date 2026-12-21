package fullclanker.alchemist;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import fullclanker.alchemist.domain.port.out.TagRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.observation.DefaultVectorStoreObservationConvention;
import org.springframework.ai.vectorstore.observation.VectorStoreObservationDocumentation.HighCardinalityKeyNames;
import org.springframework.ai.vectorstore.observation.VectorStoreObservationDocumentation.LowCardinalityKeyNames;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.qdrant.QdrantContainer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** GET /items/search over HTTP against a real Qdrant, with fake embeddings at fixed scores. */
@SpringBootTest(properties = {"item-index.sync.enabled=false", "search.min-score=0.5",
		"search.similar-min-score=0.5"})
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@Transactional
@DirtiesContext
class ItemSearchQdrantTest {

	@ServiceConnection
	static final QdrantContainer QDRANT = QdrantTestContainer.QDRANT;

	private static final String QUERY = "something hot";

	/** Each indexed text's cosine similarity to the query; water, earth and air keep hash vectors near 0. */
	private static final Map<String, Double> SCORES = Map.of(
			"Phoenix: hot, mythical", 0.99,
			"Lava: hot, molten", 0.95,
			"Volcano: hot, mountain", 0.9,
			"fire: hot", 0.8,
			"Steam: hot, wet", 0.7,
			"Ice: cold, solid", 0.2);

	private static final List<Observation.Context> stoppedObservations = new CopyOnWriteArrayList<>();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private ItemSearch itemSearch;

	@Autowired
	private ItemRepository items;

	@Autowired
	private TagRepository tags;

	@Autowired
	private UserRepository users;

	@Autowired
	private UserItemRepository userItems;

	@BeforeEach
	void indexItems() {
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, "Lava", "🌋", "hot", "molten");
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, "Volcano", "🌋", "hot", "mountain");
		saveItemOwnedBy(TestPlayer.USERNAME, "Steam", "🌫️", "hot", "wet");
		saveItemOwnedBy(TestPlayer.USERNAME, "Ice", "🧊", "cold", "solid");
		List<ItemDto> indexed = new ArrayList<>(items.findAllByOrderByIdAsc().stream().map(ItemDto::from).toList());
		indexed.add(new ItemDto(9999L, "Phoenix", "🐦", null, List.of("hot", "mythical"), null));
		itemSearch.recreate();
		itemSearch.add(indexed);
		stoppedObservations.clear();
	}

	@Test
	void scopeAllReturnsTheBestMatchesFirstWithTheItemFieldsAndScore() {
		var json = assertThat(mvc.get().uri("/items/search").param("q", QUERY).param("scope", "all"))
				.hasStatusOk()
				.bodyJson();

		json.extractingPath("$[*].name").asArray().containsExactly("Lava", "Volcano", "fire", "Steam");
		json.extractingPath("$[0]").asMap()
				.containsOnlyKeys("id", "name", "emoji", "iconUrl", "tags", "discoveredBy", "score");
		json.extractingPath("$[0].emoji").isEqualTo("🌋");
		json.extractingPath("$[0].tags").asArray().containsExactly("hot", "molten");
		json.extractingPath("$[0].discoveredBy").isEqualTo(TestPlayer.OTHER_USERNAME);
		json.extractingPath("$[0].score").convertTo(Double.class)
				.satisfies(score -> assertThat(score).isCloseTo(0.95, within(1e-4)));
		json.extractingPath("$[3].score").convertTo(Double.class)
				.satisfies(score -> assertThat(score).isCloseTo(0.7, within(1e-4)));
	}

	@Test
	void scopeMineReturnsOnlyOwnedItemsEvenWhenOthersScoreHigher() {
		assertThat(mvc.get().uri("/items/search").param("q", QUERY).param("scope", "mine"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "Steam");
	}

	@Test
	void scopeDefaultsToMine() {
		assertThat(mvc.get().uri("/items/search").param("q", QUERY))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "Steam");
	}

	@Test
	void queryIsStrippedBeforeTheSearch() {
		assertThat(mvc.get().uri("/items/search").param("q", " \t" + QUERY + " ").param("scope", "ALL"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("Lava", "Volcano", "fire", "Steam");
	}

	@Test
	void queryOfOneHundredCodePointsIsAccepted() {
		assertThat(mvc.get().uri("/items/search").param("q", "🔥".repeat(100) + " "))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void eachSearchLogsOneLineWithoutTheQuery(CapturedOutput output) {
		assertThat(mvc.get().uri("/items/search").param("q", QUERY).param("scope", "all")).hasStatusOk();

		assertThat(output.getAll().lines().filter(line -> line.contains("Item search:")))
				.singleElement()
				.satisfies(line -> assertThat(line).contains("INFO")
						.matches(".*Item search: user=player scope=ALL hits=4 \\(duration=\\d+ ms\\)$"));
		assertThat(output).doesNotContain(QUERY);
	}

	@ParameterizedTest
	@ValueSource(strings = {"all", "mine"})
	void searchObservationHasNoQueryContentOrFilter(String scope) {
		assertThat(mvc.get().uri("/items/search").param("q", QUERY).param("scope", scope)).hasStatusOk();

		assertThat(stoppedObservations)
				.filteredOn(context -> DefaultVectorStoreObservationConvention.DEFAULT_NAME.equals(context.getName()))
				.filteredOn(context -> "query".equals(lowCardinalityValue(context, LowCardinalityKeyNames.DB_OPERATION_NAME)))
				.singleElement()
				.satisfies(context -> {
					assertThat(context.getHighCardinalityKeyValue(HighCardinalityKeyNames.DB_COLLECTION_NAME.asString()))
							.as("the convention's other tags are still there").isNotNull();
					assertThat(context.getHighCardinalityKeyValue(HighCardinalityKeyNames.DB_VECTOR_QUERY_CONTENT.asString()))
							.isNull();
					assertThat(context.getHighCardinalityKeyValue(HighCardinalityKeyNames.DB_VECTOR_QUERY_FILTER.asString()))
							.isNull();
				});
	}

	private static String lowCardinalityValue(Observation.Context context, LowCardinalityKeyNames key) {
		var keyValue = context.getLowCardinalityKeyValue(key.asString());
		return keyValue == null ? null : keyValue.getValue();
	}

	private void saveItemOwnedBy(String username, String name, String emoji, String... tagNames) {
		Set<Tag> itemTags = Arrays.stream(tagNames)
				.map(tagName -> tags.findByName(tagName).orElseGet(() -> tags.save(new Tag(tagName))))
				.collect(Collectors.toSet());
		var user = users.findByUsernameIgnoreCase(username).orElseThrow();
		Item item = items.save(new Item(name, emoji, itemTags, user));
		userItems.addIfMissing(user, item);
	}

	@TestConfiguration
	static class FakeEmbeddingsAndObservations {

		@Bean
		@Primary
		EmbeddingModel fakeEmbeddingModel() {
			return FakeEmbeddingModel.scoring(QUERY, SCORES);
		}

		@Bean
		ObservationHandler<Observation.Context> stoppedObservationRecorder() {
			return new ObservationHandler<>() {

				@Override
				public void onStop(Observation.Context context) {
					stoppedObservations.add(context);
				}

				@Override
				public boolean supportsContext(Observation.Context context) {
					return true;
				}

			};
		}

	}

}

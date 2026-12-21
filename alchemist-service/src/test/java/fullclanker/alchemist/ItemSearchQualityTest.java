package fullclanker.alchemist;

import com.github.dockerjava.api.model.Image;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import fullclanker.alchemist.domain.port.out.TagRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.ollama.OllamaContainer;
import org.testcontainers.qdrant.QdrantContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Search quality on the real all-minilm (in Ollama) and Qdrant, which sets search.min-score (search) and
 * search.similar-min-score (combine's similar items); prints each query's ranking.
 * Run with OLLAMA_TESTS=true; the first run pulls the Ollama image and all-minilm and keeps both in a local image.
 */
@SpringBootTest(properties = {"item-index.sync.enabled=false", "ollama.read-timeout=60s"})
@EnabledIfEnvironmentVariable(named = "OLLAMA_TESTS", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
class ItemSearchQualityTest {

	/** Same tag as compose.yaml's ollama service. */
	static final String OLLAMA_IMAGE = "ollama/ollama:0.40.24";

	/** The Ollama image with all-minilm pulled, committed after the first run. */
	private static final String OLLAMA_WITH_MODEL_IMAGE =
			"fullclanker-ollama-all-minilm:" + DockerImageName.parse(OLLAMA_IMAGE).getVersionPart();

	@ServiceConnection
	static final QdrantContainer QDRANT = QdrantTestContainer.QDRANT;

	@ServiceConnection
	static final OllamaContainer OLLAMA = startOllama();

	/** Name, emoji and tags of the items seeded next to the 4 base items. */
	private static final List<List<String>> SEEDED = List.of(
			List.of("Steam", "🌫️", "gas", "hot", "wet"),
			List.of("Lava", "🌋", "hot", "molten"),
			List.of("Mud", "🟤", "earthy", "wet"),
			List.of("Ice", "🧊", "cold", "solid"),
			List.of("Snow", "❄️", "cold", "white"),
			List.of("Volcano", "🌋", "hot", "mountain"),
			List.of("Obsidian", "🪨", "glass", "volcanic"),
			List.of("Cloud", "☁️", "sky", "wet"),
			List.of("Rain", "🌧️", "falling", "water"),
			List.of("Dust", "💨", "dry", "earthy"),
			List.of("Sand", "🏖️", "dry", "grains"),
			List.of("Glass", "🪟", "clear", "solid"),
			List.of("Stone", "🪨", "hard", "solid"),
			List.of("Plant", "🌱", "green", "living"),
			List.of("Tree", "🌳", "living", "wood"),
			List.of("Ocean", "🌊", "salty", "water"),
			List.of("Lightning", "⚡", "bright", "electric"),
			List.of("Sun", "☀️", "bright", "hot"),
			List.of("Swamp", "🐊", "muddy", "wet"),
			List.of("Ash", "🩶", "dusty", "grey"),
			List.of("Smoke", "💨", "gas", "grey"),
			List.of("Brick", "🧱", "hard", "red"));

	@Value("${search.min-score}")
	private double minScore;

	@Value("${search.similar-min-score}")
	private double similarMinScore;

	@Autowired
	private EmbeddingModel embeddingModel;

	@Autowired
	private ItemSearch itemSearch;

	@Autowired
	private ItemRepository items;

	@Autowired
	private TagRepository tags;

	/** Every item, by name, as it is indexed. */
	private Map<String, ItemDto> byName;

	@BeforeAll
	void seedAndIndex() {
		for (List<String> seeded : SEEDED) {
			Set<Tag> itemTags = seeded.subList(2, seeded.size()).stream()
					.map(tagName -> tags.findByName(tagName).orElseGet(() -> tags.save(new Tag(tagName))))
					.collect(Collectors.toSet());
			items.save(new Item(seeded.get(0), seeded.get(1), itemTags));
		}
		List<ItemDto> all = items.findAllByOrderByIdAsc().stream().map(ItemDto::from).toList();
		byName = all.stream().collect(Collectors.toMap(ItemDto::name, Function.identity()));
		itemSearch.recreate();
		itemSearch.add(all);
	}

	static Stream<Arguments> searches() {
		return Stream.of(
				Arguments.of("something hot", "Lava", "Tree"),
				Arguments.of("something cold", "Ice", "Brick"),
				Arguments.of("frozen water", "Ice", "Lightning"),
				Arguments.of("molten rock", "Lava", "Cloud"),
				Arguments.of("falls from the sky", "Rain", "Brick"),
				Arguments.of("a mountain that erupts", "Volcano", "Glass"),
				Arguments.of("wet dirt", "Mud", "Lightning"),
				Arguments.of("white and cold", "Snow", "Tree"),
				Arguments.of("a tall plant made of wood", "Tree", "Lightning"),
				Arguments.of("salty sea water", "Ocean", "Brick"),
				Arguments.of("electric flash in a storm", "Lightning", "Sand"));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("searches")
	void searchFindsTheExpectedItem(String query, String expected, String unrelated) {
		assertFound(query, List.of(), expected, unrelated, "min-score", minScore);
	}

	/** Combine's similar-items search: both inputs in stored form, without the inputs. */
	static Stream<Arguments> combines() {
		return Stream.of(
				Arguments.of("fire", "water", "Steam", "Brick"),
				Arguments.of("earth", "water", "Mud", "Lightning"),
				Arguments.of("fire", "earth", "Lava", "Cloud"));
	}

	@ParameterizedTest(name = "{0} + {1} -> {2}")
	@MethodSource("combines")
	void combineStyleQueryFindsTheSimilarItem(String a, String b, String expected, String unrelated) {
		String query = text(byName.get(a)) + "; " + text(byName.get(b));

		assertFound(query, List.of(a, b), expected, unrelated, "similar-min-score", similarMinScore);
	}

	/** ItemSearch itself always filters at search.min-score, Qdrant's threshold; the expected item must pass it too. */
	private void assertFound(String query, List<String> excluded, String expected, String unrelated,
			String thresholdName, double threshold) {
		List<Map.Entry<String, Double>> ranking = ranking(query, excluded);
		System.out.printf(Locale.ROOT, "Search quality: '%s' (%s %.2f) -> %s%n", query, thresholdName, threshold,
				ranking.stream().limit(8)
						.map(entry -> "%s %.3f".formatted(entry.getKey(), entry.getValue()))
						.collect(Collectors.joining(", ")));
		Map<String, Double> scores = ranking.stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
		System.out.printf(Locale.ROOT, "Search quality: '%s' (%s %.2f) expected %s %.3f, unrelated %s %.3f%n", query,
				thresholdName, threshold, expected, scores.get(expected), unrelated, scores.get(unrelated));

		assertThat(ranking.stream().limit(5).map(Map.Entry::getKey)).as("top 5 for '%s'", query).contains(expected);
		assertThat(scores.get(expected)).as("%s for '%s'", expected, query).isGreaterThanOrEqualTo(threshold);
		assertThat(scores.get(unrelated)).as("%s for '%s'", unrelated, query).isLessThan(threshold);
		List<Long> excludedIds = excluded.stream().map(name -> byName.get(name).id()).toList();
		assertThat(itemSearch.search(query, null, excludedIds, 5)).extracting(ItemMatch::itemId)
				.as("ItemSearch for '%s'", query).contains(byName.get(expected).id());
	}

	/** Every item but the excluded ones, by cosine similarity to the query, best first. */
	private List<Map.Entry<String, Double>> ranking(String query, List<String> excluded) {
		List<ItemDto> candidates = byName.values().stream().filter(item -> !excluded.contains(item.name())).toList();
		float[] queryVector = embeddingModel.embed(query);
		List<float[]> vectors = embeddingModel.embed(candidates.stream().map(ItemSearchQualityTest::text).toList());
		return IntStream.range(0, candidates.size())
				.mapToObj(i -> Map.entry(candidates.get(i).name(), cosine(queryVector, vectors.get(i))))
				.sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
				.toList();
	}

	/** The indexed text, as QdrantItemSearch stores it. */
	private static String text(ItemDto item) {
		return item.name() + ": " + String.join(", ", item.tags());
	}

	private static double cosine(float[] a, float[] b) {
		double dot = 0;
		double normA = 0;
		double normB = 0;
		for (int i = 0; i < a.length; i++) {
			dot += a[i] * b[i];
			normA += a[i] * a[i];
			normB += b[i] * b[i];
		}
		return dot / Math.sqrt(normA * normB);
	}

	/** Ollama with all-minilm; the first run pulls the model and commits the container to a local image. */
	private static OllamaContainer startOllama() {
		List<Image> cached = DockerClientFactory.lazyClient().listImagesCmd()
				.withReferenceFilter(OLLAMA_WITH_MODEL_IMAGE).exec();
		if (!cached.isEmpty()) {
			OllamaContainer container = cpuOnly(new OllamaContainer(
					DockerImageName.parse(OLLAMA_WITH_MODEL_IMAGE).asCompatibleSubstituteFor("ollama/ollama")));
			container.start();
			return container;
		}
		OllamaContainer container = cpuOnly(new OllamaContainer(OLLAMA_IMAGE));
		container.start();
		try {
			ExecResult pull = container.execInContainer("ollama", "pull", "all-minilm");
			if (pull.getExitCode() != 0) {
				throw new IllegalStateException("ollama pull all-minilm failed: " + pull.getStderr());
			}
		} catch (IOException | InterruptedException e) {
			throw new IllegalStateException("ollama pull all-minilm failed", e);
		}
		container.commitToImage(OLLAMA_WITH_MODEL_IMAGE);
		return container;
	}

	/**
	 * Drops the GPU request OllamaContainer adds when Docker lists an nvidia runtime, which fails to start without a GPU
	 * (e.g. Docker Desktop on WSL); runs after it, so it wins. Compose's ollama runs on the CPU too.
	 */
	private static OllamaContainer cpuOnly(OllamaContainer container) {
		return container.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withDeviceRequests(List.of()));
	}

}

package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.FakeEmbeddingModel;
import fullclanker.alchemist.QdrantTestContainer;
import fullclanker.alchemist.config.VectorStoreClientConfig;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Common.PointId;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.qdrant.client.grpc.JsonWithInt.Value;
import io.qdrant.client.grpc.Points.PointStruct;
import io.qdrant.client.grpc.Points.RetrievedPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.qdrant.QdrantVectorStore;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantVectorStoreProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static io.qdrant.client.PointIdFactory.id;
import static io.qdrant.client.ValueFactory.nullValue;
import static io.qdrant.client.ValueFactory.value;
import static io.qdrant.client.VectorsFactory.vectors;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class QdrantItemSearchTest {

	private static final QdrantClient QDRANT = QdrantTestContainer.client(Duration.ofSeconds(2));

	private static final double MIN_SCORE = 0.5;

	private static final String QUERY = "something hot";

	private static final ItemDto FIRE = item(1, "fire", "hot");
	private static final ItemDto LAVA = item(5, "Lava", "hot", "molten");
	private static final ItemDto VOLCANO = item(6, "Volcano", "hot", "mountain");
	private static final ItemDto STEAM = item(7, "Steam", "hot", "wet");
	private static final ItemDto SUN = item(8, "Sun", "bright", "hot");
	private static final ItemDto EMBER = item(9, "Ember", "glowing", "hot");
	private static final ItemDto ICE = item(10, "Ice", "cold", "solid");
	private static final ItemDto SNOW = item(11, "Snow", "cold", "white");

	private final String collection = "items-test-" + UUID.randomUUID();

	@Test
	void storesEachItemAsOnePointWithItsTextAndItemId() throws Exception {
		QdrantItemSearch search = search(FakeEmbeddingModel.working());
		search.recreate();

		search.add(List.of(item(7, "Steam", "hot", "wet")));

		List<RetrievedPoint> points = QDRANT
				.retrieveAsync(collection, id(UUID.fromString("f3a50b0b-ab43-3991-90d8-a9b9b06efe03")), null)
				.get();
		assertThat(points).hasSize(1);
		Map<String, Value> payload = points.getFirst().getPayloadMap();
		assertThat(payload.get("doc_content").getStringValue()).isEqualTo("Steam: hot, wet");
		assertThat(payload.get("itemId").hasStringValue()).isTrue();
		assertThat(payload.get("itemId").getStringValue()).isEqualTo("7");
	}

	@Test
	void addingTheSameItemTwiceKeepsOnePoint() {
		QdrantItemSearch search = search(FakeEmbeddingModel.working());
		search.recreate();

		search.add(List.of(item(7, "Steam", "hot", "wet")));
		search.add(List.of(item(7, "Steam", "hot", "wet")));

		assertThat(search.count()).hasValue(1);
	}

	@Test
	void countIsEmptyWhenTheCollectionIsMissing() {
		assertThat(search(FakeEmbeddingModel.working()).count()).isEmpty();
	}

	@Test
	void recreateCreatesAMissingCollection() {
		QdrantItemSearch search = search(FakeEmbeddingModel.working());

		search.recreate();

		assertThat(search.count()).hasValue(0);
	}

	@Test
	void recreateEmptiesTheCollectionWithCosineAnd384Dimensions() throws Exception {
		QdrantItemSearch search = search(FakeEmbeddingModel.working());
		search.recreate();
		search.add(List.of(item(1, "fire", "hot"), item(2, "water", "fluid")));

		search.recreate();

		assertThat(search.count()).hasValue(0);
		VectorParams params = QDRANT.getCollectionInfoAsync(collection).get()
				.getConfig().getParams().getVectorsConfig().getParams();
		assertThat(params.getDistance()).isEqualTo(Distance.Cosine);
		assertThat(params.getSize()).isEqualTo(384);
	}

	@Test
	void checkEmbeddingsPassesWithAWorkingModel() {
		assertThatCode(() -> search(FakeEmbeddingModel.working()).checkEmbeddings()).doesNotThrowAnyException();
	}

	@Test
	void checkEmbeddingsFailsWhenTheModelFails() {
		assertThatThrownBy(() -> search(FakeEmbeddingModel.failing()).checkEmbeddings())
				.isInstanceOf(ItemSearchUnavailableException.class);
	}

	@Test
	void checkEmbeddingsFailsWhenTheModelReturnsAnotherSize() {
		assertThatThrownBy(() -> search(FakeEmbeddingModel.withDimensions(768)).checkEmbeddings())
				.isInstanceOf(ItemSearchUnavailableException.class)
				.hasMessage("Embedding model returns 768 dimensions, the collection expects 384");
	}

	@Test
	void failingModelDuringAddIsUnavailable() {
		search(FakeEmbeddingModel.working()).recreate();

		assertThatThrownBy(() -> search(FakeEmbeddingModel.failing()).add(List.of(item(1, "fire", "hot"))))
				.isInstanceOf(ItemSearchUnavailableException.class);
	}

	@Test
	void addToAMissingCollectionIsUnavailable() {
		assertThatThrownBy(() -> search(FakeEmbeddingModel.working()).add(List.of(item(1, "fire", "hot"))))
				.isInstanceOf(ItemSearchUnavailableException.class)
				.hasMessageContaining("NOT_FOUND");
	}

	@Test
	void qdrantDownIsUnavailable() throws IOException {
		try (QdrantClient down = clientAt(closedPort(), Duration.ofSeconds(2))) {
			assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
				assertThatThrownBy(() -> search(down, FakeEmbeddingModel.working()).count())
						.isInstanceOf(ItemSearchUnavailableException.class);
			});
		}
	}

	@Test
	void hangingQdrantIsUnavailableWithinTheTimeout() throws IOException {
		try (ServerSocket silent = new ServerSocket(0);
				QdrantClient hanging = clientAt(silent.getLocalPort(), Duration.ofMillis(300))) {
			assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
				assertThatThrownBy(() -> search(hanging, FakeEmbeddingModel.working()).recreate())
						.isInstanceOf(ItemSearchUnavailableException.class);
			});
		}
	}

	@Test
	void interruptedCountIsUnavailableAndKeepsTheInterrupt() {
		QdrantItemSearch search = search(FakeEmbeddingModel.working());
		Thread.currentThread().interrupt();
		try {
			assertThatThrownBy(search::count).isInstanceOf(ItemSearchUnavailableException.class);
			assertThat(Thread.currentThread().isInterrupted()).isTrue();
		} finally {
			Thread.interrupted();
		}
	}

	@Test
	void interruptedAddIsUnavailableAndKeepsTheInterrupt() {
		QdrantItemSearch search = search(FakeEmbeddingModel.working());
		search.recreate();
		Thread.currentThread().interrupt();
		try {
			assertThatThrownBy(() -> search.add(List.of(item(1, "fire", "hot"))))
					.isInstanceOf(ItemSearchUnavailableException.class);
			assertThat(Thread.currentThread().isInterrupted()).isTrue();
		} finally {
			Thread.interrupted();
		}
	}

	@Test
	void searchReturnsTheBestMatchesFirstUpToTheLimitWithTheirCosineSimilarity() {
		QdrantItemSearch search = indexed(Map.of(SUN, 0.8, LAVA, 0.95, EMBER, 0.7, VOLCANO, 0.9, STEAM, 0.75,
				FIRE, 0.85));

		List<ItemMatch> matches = search.search(QUERY, null, List.of(), 5);

		assertThat(matches).extracting(ItemMatch::itemId).containsExactly(5L, 6L, 1L, 8L, 7L);
		assertThat(matches).extracting(ItemMatch::score).satisfiesExactly(
				score -> assertThat(score).isCloseTo(0.95, within(1e-4)),
				score -> assertThat(score).isCloseTo(0.9, within(1e-4)),
				score -> assertThat(score).isCloseTo(0.85, within(1e-4)),
				score -> assertThat(score).isCloseTo(0.8, within(1e-4)),
				score -> assertThat(score).isCloseTo(0.75, within(1e-4)));
	}

	@Test
	void matchesBelowTheMinScoreDontCount() {
		QdrantItemSearch search = indexed(Map.of(LAVA, 0.9, SUN, 0.55, ICE, 0.2, SNOW, 0.45));

		assertThat(search.search(QUERY, null, List.of(), 5)).extracting(ItemMatch::itemId).containsExactly(5L, 8L);
	}

	@Test
	void noMatchAtOrAboveTheMinScoreIsEmpty() {
		QdrantItemSearch search = indexed(Map.of(ICE, 0.2, SNOW, -0.3));

		assertThat(search.search(QUERY, null, List.of(), 5)).isEmpty();
	}

	@Test
	void onlyIdsAreSearchedEvenWhenOtherItemsScoreHigher() {
		QdrantItemSearch search = indexed(Map.of(LAVA, 0.95, VOLCANO, 0.9, FIRE, 0.7, STEAM, 0.6, ICE, 0.1));

		assertThat(search.search(QUERY, List.of(1L, 7L, 10L), List.of(), 2))
				.extracting(ItemMatch::itemId).containsExactly(1L, 7L);
	}

	@Test
	void excludedItemsAreNeverReturned() {
		QdrantItemSearch search = indexed(Map.of(LAVA, 0.95, VOLCANO, 0.9, FIRE, 0.7));

		assertThat(search.search(QUERY, null, List.of(5L, 1L), 5)).extracting(ItemMatch::itemId).containsExactly(6L);
	}

	@Test
	void onlyIdsWithoutTheExcludedOnesAreSearched() {
		QdrantItemSearch search = indexed(Map.of(LAVA, 0.95, VOLCANO, 0.9, FIRE, 0.7, STEAM, 0.6));

		assertThat(search.search(QUERY, Set.of(5L, 1L, 7L), List.of(5L), 5))
				.extracting(ItemMatch::itemId).containsExactly(1L, 7L);
	}

	@Test
	void emptyOnlyIdsReturnNothingWithoutCallingQdrant() throws IOException {
		try (QdrantClient down = clientAt(closedPort(), Duration.ofSeconds(2))) {
			assertThat(search(down, FakeEmbeddingModel.failing()).search(QUERY, List.of(), List.of(), 5)).isEmpty();
		}
	}

	@Test
	void onlyIdsThatAreAllExcludedReturnNothingWithoutCallingQdrant() throws IOException {
		try (QdrantClient down = clientAt(closedPort(), Duration.ofSeconds(2))) {
			assertThat(search(down, FakeEmbeddingModel.failing()).search(QUERY, List.of(5L), List.of(5L), 5)).isEmpty();
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void pointsWithAMissingOrNonNumericItemIdAreSkippedWithAWarn(CapturedOutput output) throws Exception {
		FakeEmbeddingModel model = FakeEmbeddingModel.scoring(QUERY,
				Map.of(text(LAVA), 0.9, "Phoenix: hot, mythical", 0.95, "Dragon: hot, scaly", 0.85));
		QdrantItemSearch search = search(model);
		search.recreate();
		search.add(List.of(LAVA));
		String missing = UUID.randomUUID().toString();
		String notANumber = UUID.randomUUID().toString();
		QDRANT.upsertAsync(collection, List.of(
				PointStruct.newBuilder()
						.setId(id(UUID.fromString(missing)))
						.setVectors(vectors(model.embed("Phoenix: hot, mythical")))
						.putPayload("doc_content", value("Phoenix: hot, mythical"))
						.build(),
				PointStruct.newBuilder()
						.setId(id(UUID.fromString(notANumber)))
						.setVectors(vectors(model.embed("Dragon: hot, scaly")))
						.putPayload("doc_content", value("Dragon: hot, scaly"))
						.putPayload("itemId", value("dragon"))
						.build())).get();

		assertThat(search.search(QUERY, null, List.of(), 5)).extracting(ItemMatch::itemId).containsExactly(5L);
		assertThat(output.getAll().lines()).anyMatch(line -> line.contains("WARN")
				&& line.contains("Item search skipped point " + missing + ": itemId is missing or not a number"));
		assertThat(output.getAll().lines()).anyMatch(line -> line.contains("WARN")
				&& line.contains("Item search skipped point " + notANumber + ": itemId is missing or not a number"));
		assertThat(output).doesNotContain(QUERY);
	}

	/** Points Spring AI can't turn into a Document, at a score above Lava's 0.9 and Steam's 0.6. */
	static Stream<Arguments> pointsSpringAiCannotRead() {
		return Stream.of(
				Arguments.of("null itemId", id(UUID.fromString("0f8e5b52-4c1d-4e0a-9b6f-2d7c3a1e8f40")), true,
						nullValue(), List.of(5L, 7L), "0f8e5b52-4c1d-4e0a-9b6f-2d7c3a1e8f40"),
				Arguments.of("no doc_content", id(UUID.fromString("5a2c7e91-8b3d-4f6a-a1c4-9e0d2b7f3c58")), false,
						value("12"), List.of(12L, 5L, 7L), null),
				Arguments.of("numeric point id", id(12), true, value("12"), List.of(12L, 5L, 7L), null));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pointsSpringAiCannotRead")
	@ExtendWith(OutputCaptureExtension.class)
	void pointsSpringAiCannotReadDontFailTheSearch(String name, PointId pointId, boolean withText, Value itemId,
			List<Long> expected, String skippedPoint, CapturedOutput output) throws Exception {
		FakeEmbeddingModel model = FakeEmbeddingModel.scoring(QUERY,
				Map.of(text(LAVA), 0.9, text(STEAM), 0.6, "Dragon: hot, scaly", 0.95));
		QdrantItemSearch search = search(model);
		search.recreate();
		search.add(List.of(LAVA, STEAM));
		PointStruct.Builder point = PointStruct.newBuilder()
				.setId(pointId)
				.setVectors(vectors(model.embed("Dragon: hot, scaly")))
				.putPayload("itemId", itemId);
		if (withText) {
			point.putPayload("doc_content", value("Dragon: hot, scaly"));
		}
		QDRANT.upsertAsync(collection, List.of(point.build())).get();

		assertThat(search.search(QUERY, null, List.of(), 5)).extracting(ItemMatch::itemId)
				.containsExactlyElementsOf(expected);
		if (skippedPoint != null) {
			assertThat(output.getAll().lines()).anyMatch(line -> line.contains("WARN")
					&& line.contains("Item search skipped point " + skippedPoint + ": itemId is missing or not a number"));
		}
		assertThat(output).doesNotContain(QUERY);
	}

	@Test
	void searchIsUnavailableWhileQdrantIsDown() throws IOException {
		try (QdrantClient down = clientAt(closedPort(), Duration.ofSeconds(2))) {
			assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
				assertThatThrownBy(() -> search(down, FakeEmbeddingModel.working()).search(QUERY, null, List.of(), 5))
						.isInstanceOf(ItemSearchUnavailableException.class);
			});
		}
	}

	@Test
	void searchIsUnavailableWhenTheModelFails() {
		search(FakeEmbeddingModel.working()).recreate();

		assertThatThrownBy(() -> search(FakeEmbeddingModel.failing()).search(QUERY, null, List.of(), 5))
				.isInstanceOf(ItemSearchUnavailableException.class);
	}

	/** A fresh collection holding the items, each at its cosine similarity to {@link #QUERY}. */
	private QdrantItemSearch indexed(Map<ItemDto, Double> scores) {
		Map<String, Double> byText = new HashMap<>();
		scores.forEach((item, score) -> byText.put(text(item), score));
		QdrantItemSearch search = search(FakeEmbeddingModel.scoring(QUERY, byText));
		search.recreate();
		search.add(List.copyOf(scores.keySet()));
		return search;
	}

	private static String text(ItemDto item) {
		return item.name() + ": " + String.join(", ", item.tags());
	}

	private QdrantItemSearch search(EmbeddingModel model) {
		return search(QDRANT, model);
	}

	private QdrantItemSearch search(QdrantClient client, EmbeddingModel model) {
		QdrantVectorStore store = QdrantVectorStore.builder(client, model)
				.collectionName(collection)
				.initializeSchema(false)
				.dimensions(384)
				.build();
		return new QdrantItemSearch(store, client, model, collection, 384, MIN_SCORE);
	}

	private static QdrantClient clientAt(int port, Duration timeout) {
		return new VectorStoreClientConfig().qdrantClient(QdrantTestContainer.connection("localhost", port),
				new QdrantVectorStoreProperties(), timeout);
	}

	private static int closedPort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	private static ItemDto item(long id, String name, String... tags) {
		return new ItemDto(id, name, "✨", null, List.of(tags), null);
	}

}

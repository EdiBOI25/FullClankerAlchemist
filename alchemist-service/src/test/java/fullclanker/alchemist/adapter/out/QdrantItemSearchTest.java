package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.FakeEmbeddingModel;
import fullclanker.alchemist.QdrantTestContainer;
import fullclanker.alchemist.config.VectorStoreClientConfig;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.qdrant.client.grpc.JsonWithInt.Value;
import io.qdrant.client.grpc.Points.RetrievedPoint;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.qdrant.QdrantVectorStore;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantVectorStoreProperties;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.qdrant.client.PointIdFactory.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class QdrantItemSearchTest {

	private static final QdrantClient QDRANT = QdrantTestContainer.client(Duration.ofSeconds(2));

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

	private QdrantItemSearch search(EmbeddingModel model) {
		return search(QDRANT, model);
	}

	private QdrantItemSearch search(QdrantClient client, EmbeddingModel model) {
		QdrantVectorStore store = QdrantVectorStore.builder(client, model)
				.collectionName(collection)
				.initializeSchema(false)
				.dimensions(384)
				.build();
		return new QdrantItemSearch(store, client, model, collection, 384);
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

package fullclanker.alchemist.config;

import fullclanker.alchemist.FakeEmbeddingModel;
import fullclanker.alchemist.QdrantTestContainer;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Points.ScrollPoints;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.qdrant.QdrantContainer;

import java.time.Duration;
import java.util.List;

import static io.qdrant.client.WithPayloadSelectorFactory.enable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = "item-index.sync.enabled=true")
@DirtiesContext
class ItemIndexStartupTest {

	@ServiceConnection
	static final QdrantContainer QDRANT = QdrantTestContainer.QDRANT;

	@Autowired
	private QdrantClient qdrant;

	@Autowired
	private ItemRepository items;

	@Value("${spring.ai.vectorstore.qdrant.collection-name}")
	private String collection;

	@Test
	void baseItemsAreIndexedOnceTheAppIsReady() {
		List<String> baseItemIds = Item.BASE_NAMES.stream()
				.map(name -> String.valueOf(items.findByNameIgnoreCase(name).orElseThrow().getId()))
				.toList();

		await().atMost(Duration.ofSeconds(10))
				.untilAsserted(() -> assertThat(indexedItemIds()).containsExactlyInAnyOrderElementsOf(baseItemIds));
	}

	/** The itemId payload of every point in the app's collection. */
	private List<String> indexedItemIds() throws Exception {
		if (!qdrant.collectionExistsAsync(collection).get()) {
			return List.of();
		}
		ScrollPoints scroll = ScrollPoints.newBuilder()
				.setCollectionName(collection)
				.setLimit(100)
				.setWithPayload(enable(true))
				.build();
		return qdrant.scrollAsync(scroll).get().getResultList().stream()
				.map(point -> point.getPayloadMap().get("itemId").getStringValue())
				.toList();
	}

	@TestConfiguration
	static class FakeEmbeddings {

		@Bean
		@Primary
		EmbeddingModel fakeEmbeddingModel() {
			return FakeEmbeddingModel.working();
		}

	}

}

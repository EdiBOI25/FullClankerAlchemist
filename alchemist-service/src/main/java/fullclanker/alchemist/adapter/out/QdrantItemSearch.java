package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.Callable;

@Component
public class QdrantItemSearch implements ItemSearch {

	private final VectorStore store;

	private final QdrantClient qdrant;

	private final EmbeddingModel embeddings;

	private final String collection;

	private final int dimensions;

	public QdrantItemSearch(VectorStore store, QdrantClient qdrant, EmbeddingModel embeddings,
			@Value("${spring.ai.vectorstore.qdrant.collection-name}") String collection,
			@Value("${spring.ai.vectorstore.qdrant.dimensions}") int dimensions) {
		this.store = store;
		this.qdrant = qdrant;
		this.embeddings = embeddings;
		this.collection = collection;
		this.dimensions = dimensions;
	}

	@Override
	public void add(List<ItemDto> items) {
		unavailableOnFailure(() -> {
			store.add(items.stream().map(QdrantItemSearch::toDocument).toList());
			return null;
		});
	}

	@Override
	public OptionalLong count() {
		return unavailableOnFailure(() -> qdrant.collectionExistsAsync(collection).get()
				? OptionalLong.of(qdrant.countAsync(collection, null, true, null).get())
				: OptionalLong.empty());
	}

	@Override
	public void recreate() {
		unavailableOnFailure(() -> {
			if (qdrant.collectionExistsAsync(collection).get()) {
				qdrant.deleteCollectionAsync(collection).get();
			}
			VectorParams params = VectorParams.newBuilder().setDistance(Distance.Cosine).setSize(dimensions).build();
			return qdrant.createCollectionAsync(collection, params).get();
		});
	}

	@Override
	public void checkEmbeddings() {
		float[] probe = unavailableOnFailure(() -> embeddings.embed("probe"));
		if (probe.length != dimensions) {
			throw new ItemSearchUnavailableException(
					"Embedding model returns %d dimensions, the collection expects %d".formatted(probe.length, dimensions));
		}
	}

	/** One point per item: a name-based UUID, its name and tags, and its id. */
	private static Document toDocument(ItemDto item) {
		return Document.builder()
				.id(UUID.nameUUIDFromBytes(("item:" + item.id()).getBytes(StandardCharsets.UTF_8)).toString())
				.text(item.name() + ": " + String.join(", ", item.tags()))
				.metadata("itemId", String.valueOf(item.id()))
				.build();
	}

	/** Runs a Qdrant or Ollama call; any failure becomes ItemSearchUnavailableException. */
	private static <T> T unavailableOnFailure(Callable<T> action) {
		try {
			return action.call();
		} catch (Exception e) {
			for (Throwable cause = e; cause != null; cause = cause.getCause()) {
				if (cause instanceof InterruptedException) {
					Thread.currentThread().interrupt();
				}
			}
			throw new ItemSearchUnavailableException("Qdrant or Ollama failed: " + e.getMessage(), e);
		}
	}

}

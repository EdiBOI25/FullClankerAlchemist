package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import io.qdrant.client.ConditionFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.WithPayloadSelectorFactory;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.qdrant.client.grpc.Common.Condition;
import io.qdrant.client.grpc.Common.PointId;
import io.qdrant.client.grpc.Points.SearchPoints;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.Filter.ExpressionType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.Callable;

@Component
public class QdrantItemSearch implements ItemSearch {

	private static final Logger log = LoggerFactory.getLogger(QdrantItemSearch.class);

	private static final String ITEM_ID = "itemId";

	private final VectorStore store;

	private final QdrantClient qdrant;

	private final EmbeddingModel embeddings;

	private final String collection;

	private final int dimensions;

	private final double minScore;

	public QdrantItemSearch(VectorStore store, QdrantClient qdrant, EmbeddingModel embeddings,
			@Value("${spring.ai.vectorstore.qdrant.collection-name}") String collection,
			@Value("${spring.ai.vectorstore.qdrant.dimensions}") int dimensions,
			@Value("${search.min-score}") double minScore) {
		this.store = store;
		this.qdrant = qdrant;
		this.embeddings = embeddings;
		this.collection = collection;
		this.dimensions = dimensions;
		this.minScore = minScore;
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

	@Override
	public List<ItemMatch> search(String text, Collection<Long> onlyIds, Collection<Long> excludeIds, int limit) {
		ExpressionType filterType = null;
		List<String> filterIds = List.of();
		// Only ever one in or nin: Spring AI's Qdrant converter drops grouped expressions (spring-ai#7440)
		if (onlyIds != null) {
			filterIds = onlyIds.stream()
					.filter(id -> !excludeIds.contains(id))
					.distinct()
					.map(String::valueOf)
					.toList();
			if (filterIds.isEmpty()) {
				return List.of();
			}
			filterType = ExpressionType.IN;
		} else if (!excludeIds.isEmpty()) {
			filterIds = excludeIds.stream().distinct().map(String::valueOf).toList();
			filterType = ExpressionType.NIN;
		}
		SearchRequest request = SearchRequest.builder()
				.query(text)
				.topK(limit)
				.similarityThreshold(minScore)
				.filterExpression(filterType == null ? null
						: new Filter.Expression(filterType, new Filter.Key(ITEM_ID), new Filter.Value(filterIds)))
				.build();
		List<Document> documents;
		try {
			documents = store.similaritySearch(request);
		} catch (RuntimeException e) {
			if (!causedByIllegalArgument(e)) {
				throw unavailable(e);
			}
			// Spring AI fails the whole result when it can't build a Document from one hit (a null itemId,
			// no doc_content, a numeric point id), so search Qdrant directly and map the points ourselves
			ExpressionType type = filterType;
			List<String> ids = filterIds;
			return unavailableOnFailure(() -> searchPoints(text, type, ids, limit));
		}
		return documents.stream()
				.map(document -> toMatch(document.getMetadata().get(ITEM_ID), document.getScore(), document.getId()))
				.flatMap(Optional::stream)
				.toList();
	}

	/** The same search as Spring AI's: one embedding, the limit, the minimum score and the single itemId filter. */
	private List<ItemMatch> searchPoints(String text, ExpressionType filterType, List<String> filterIds, int limit)
			throws Exception {
		SearchPoints.Builder search = SearchPoints.newBuilder()
				.setCollectionName(collection)
				.setLimit(limit)
				.setScoreThreshold((float) minScore)
				.setWithPayload(WithPayloadSelectorFactory.enable(true));
		for (float value : embeddings.embed(text)) {
			search.addVector(value);
		}
		if (filterType != null) {
			Condition condition = filterType == ExpressionType.IN
					? ConditionFactory.matchKeywords(ITEM_ID, filterIds)
					: ConditionFactory.matchExceptKeywords(ITEM_ID, filterIds);
			search.setFilter(io.qdrant.client.grpc.Common.Filter.newBuilder().addMust(condition));
		}
		return qdrant.searchAsync(search.build()).get().stream()
				.map(point -> toMatch(itemId(point.getPayloadMap().get(ITEM_ID)), (double) point.getScore(),
						pointId(point.getId())))
				.flatMap(Optional::stream)
				.toList();
	}

	/** The payload value as Spring AI reads it: a String or a Long, else null. */
	private static Object itemId(io.qdrant.client.grpc.JsonWithInt.Value value) {
		if (value == null) {
			return null;
		}
		return switch (value.getKindCase()) {
			case STRING_VALUE -> value.getStringValue();
			case INTEGER_VALUE -> value.getIntegerValue();
			default -> null;
		};
	}

	private static String pointId(PointId id) {
		return id.hasUuid() ? id.getUuid() : String.valueOf(id.getNum());
	}

	private static boolean causedByIllegalArgument(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof IllegalArgumentException) {
				return true;
			}
		}
		return false;
	}

	/** The point's item id and score; empty, with a WARN, when its itemId is missing or not a number. */
	private static Optional<ItemMatch> toMatch(Object itemId, Double score, String pointId) {
		try {
			long id = Long.parseLong(String.valueOf(itemId));
			return Optional.of(new ItemMatch(id, score == null ? 0 : Math.clamp(score, 0.0, 1.0)));
		} catch (NumberFormatException e) {
			log.warn("Item search skipped point {}: itemId is missing or not a number", pointId);
			return Optional.empty();
		}
	}

	/** One point per item: a name-based UUID, its name and tags, and its id. */
	private static Document toDocument(ItemDto item) {
		return Document.builder()
				.id(UUID.nameUUIDFromBytes(("item:" + item.id()).getBytes(StandardCharsets.UTF_8)).toString())
				.text(item.name() + ": " + String.join(", ", item.tags()))
				.metadata(ITEM_ID, String.valueOf(item.id()))
				.build();
	}

	/** Runs a Qdrant or Ollama call; any failure becomes ItemSearchUnavailableException. */
	private static <T> T unavailableOnFailure(Callable<T> action) {
		try {
			return action.call();
		} catch (Exception e) {
			throw unavailable(e);
		}
	}

	/** Keeps an interrupt found in the causes. */
	private static ItemSearchUnavailableException unavailable(Exception failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
		}
		return new ItemSearchUnavailableException("Qdrant or Ollama failed: " + failure.getMessage(), failure);
	}

}

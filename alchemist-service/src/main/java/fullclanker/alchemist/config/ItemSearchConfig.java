package fullclanker.alchemist.config;

import io.micrometer.common.KeyValues;
import org.springframework.ai.vectorstore.observation.DefaultVectorStoreObservationConvention;
import org.springframework.ai.vectorstore.observation.VectorStoreObservationContext;
import org.springframework.ai.vectorstore.observation.VectorStoreObservationConvention;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ItemSearchConfig {

	/** Similar items are filtered from search results, so their threshold can't be below search's. */
	public ItemSearchConfig(@Value("${search.min-score}") double minScore,
			@Value("${search.similar-min-score}") double similarMinScore) {
		checkScore("search.min-score", minScore);
		checkScore("search.similar-min-score", similarMinScore);
		if (similarMinScore < minScore) {
			throw new IllegalStateException("search.similar-min-score (" + similarMinScore
					+ ") must be at least search.min-score (" + minScore + ")");
		}
	}

	private static void checkScore(String property, double score) {
		if (!(score >= 0 && score <= 1)) {
			throw new IllegalStateException(property + " must be between 0 and 1, got " + score);
		}
	}

	/**
	 * Spring AI's vector store spans without the query text (db.vector.query.content) and the filter
	 * (db.vector.query.filter: the owned or excluded item ids), so neither reaches Zipkin.
	 */
	@Bean
	public VectorStoreObservationConvention vectorStoreObservationConvention() {
		return new DefaultVectorStoreObservationConvention() {

			@Override
			protected KeyValues queryContent(KeyValues keyValues, VectorStoreObservationContext context) {
				return keyValues;
			}

			@Override
			protected KeyValues metadataFilter(KeyValues keyValues, VectorStoreObservationContext context) {
				return keyValues;
			}

		};
	}

}

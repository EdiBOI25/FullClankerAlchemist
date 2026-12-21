package fullclanker.alchemist;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Embeddings made from each text's hash, so no model is needed. */
public final class FakeEmbeddingModel implements EmbeddingModel {

	private final int dimensions;

	private final boolean failing;

	private final Map<String, float[]> fixed;

	private FakeEmbeddingModel(int dimensions, boolean failing, Map<String, float[]> fixed) {
		this.dimensions = dimensions;
		this.failing = failing;
		this.fixed = fixed;
	}

	public static FakeEmbeddingModel working() {
		return new FakeEmbeddingModel(384, false, Map.of());
	}

	public static FakeEmbeddingModel failing() {
		return new FakeEmbeddingModel(384, true, Map.of());
	}

	public static FakeEmbeddingModel withDimensions(int dimensions) {
		return new FakeEmbeddingModel(dimensions, false, Map.of());
	}

	/**
	 * Controlled scores: each text in {@code scores} gets a vector whose cosine similarity to the query's is its score
	 * (in [-1, 1]); other texts keep their hash vectors.
	 */
	public static FakeEmbeddingModel scoring(String query, Map<String, Double> scores) {
		Map<String, float[]> fixed = new HashMap<>();
		fixed.put(query, unitVector(1));
		scores.forEach((text, score) -> fixed.put(text, unitVector(score)));
		return new FakeEmbeddingModel(384, false, fixed);
	}

	/** A unit vector at the given cosine to the first axis, in the plane of the first two axes. */
	private static float[] unitVector(double cosine) {
		float[] vector = new float[384];
		vector[0] = (float) cosine;
		vector[1] = (float) Math.sqrt(1 - cosine * cosine);
		return vector;
	}

	@Override
	public EmbeddingResponse call(EmbeddingRequest request) {
		if (failing) {
			throw new IllegalStateException("embedding model is down");
		}
		List<Embedding> embeddings = new ArrayList<>();
		List<String> texts = request.getInstructions();
		for (int i = 0; i < texts.size(); i++) {
			embeddings.add(new Embedding(vector(texts.get(i)), i));
		}
		return new EmbeddingResponse(embeddings);
	}

	@Override
	public float[] embed(Document document) {
		return embed(document.getText());
	}

	@Override
	public int dimensions() {
		return dimensions;
	}

	private float[] vector(String text) {
		if (fixed.containsKey(text)) {
			return fixed.get(text).clone();
		}
		Random random = new Random(text.hashCode());
		float[] vector = new float[dimensions];
		for (int i = 0; i < dimensions; i++) {
			vector[i] = random.nextFloat() - 0.5f;
		}
		return vector;
	}

}

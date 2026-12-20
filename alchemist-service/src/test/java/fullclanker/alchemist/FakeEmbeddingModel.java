package fullclanker.alchemist;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Embeddings made from each text's hash, so no model is needed. */
public final class FakeEmbeddingModel implements EmbeddingModel {

	private final int dimensions;

	private final boolean failing;

	private FakeEmbeddingModel(int dimensions, boolean failing) {
		this.dimensions = dimensions;
		this.failing = failing;
	}

	public static FakeEmbeddingModel working() {
		return new FakeEmbeddingModel(384, false);
	}

	public static FakeEmbeddingModel failing() {
		return new FakeEmbeddingModel(384, true);
	}

	public static FakeEmbeddingModel withDimensions(int dimensions) {
		return new FakeEmbeddingModel(dimensions, false);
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
		Random random = new Random(text.hashCode());
		float[] vector = new float[dimensions];
		for (int i = 0; i < dimensions; i++) {
			vector[i] = random.nextFloat() - 0.5f;
		}
		return vector;
	}

}

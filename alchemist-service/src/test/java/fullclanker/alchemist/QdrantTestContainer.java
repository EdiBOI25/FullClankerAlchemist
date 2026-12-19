package fullclanker.alchemist;

import fullclanker.alchemist.config.VectorStoreClientConfig;
import io.qdrant.client.QdrantClient;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantConnectionDetails;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantVectorStoreProperties;
import org.testcontainers.qdrant.QdrantContainer;

import java.time.Duration;

/** One Qdrant container, with an API key, shared by every test in the JVM. */
public final class QdrantTestContainer {

	/** Same tag as compose.yaml's qdrant service. */
	public static final String IMAGE = "qdrant/qdrant:v1.19.2";

	public static final QdrantContainer QDRANT = start();

	private QdrantTestContainer() {
	}

	/** A client built by VectorStoreClientConfig. */
	public static QdrantClient client(Duration timeout) {
		return new VectorStoreClientConfig().qdrantClient(connection(QDRANT.getHost(), QDRANT.getGrpcPort()),
				new QdrantVectorStoreProperties(), timeout);
	}

	/** Connection details for the container's API key at another host and port. */
	public static QdrantConnectionDetails connection(String host, int port) {
		return new QdrantConnectionDetails() {

			@Override
			public String getHost() {
				return host;
			}

			@Override
			public int getPort() {
				return port;
			}

			@Override
			public String getApiKey() {
				return "test-api-key";
			}

		};
	}

	private static QdrantContainer start() {
		QdrantContainer container = new QdrantContainer(IMAGE).withApiKey("test-api-key");
		container.start();
		return container;
	}

}

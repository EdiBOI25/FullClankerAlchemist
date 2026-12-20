package fullclanker.alchemist.config;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import org.springframework.ai.model.ollama.autoconfigure.OllamaConnectionDetails;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantConnectionDetails;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantVectorStoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;

@Configuration
public class VectorStoreClientConfig {

	/** Qdrant client with a deadline per call and no startup version check. */
	@Bean
	public QdrantClient qdrantClient(QdrantConnectionDetails connection, QdrantVectorStoreProperties properties,
			@Value("${qdrant.timeout}") Duration timeout) {
		int port = connection.getPort();
		if (port < 1 || port > 65535) {
			throw new IllegalStateException(
					"QDRANT_PORT (spring.ai.vectorstore.qdrant.port) must be between 1 and 65535, got " + port);
		}
		QdrantGrpcClient.Builder builder = QdrantGrpcClient
				.newBuilder(connection.getHost(), port, properties.isUseTls(), false)
				.withTimeout(timeout);
		if (connection.getApiKey() != null) {
			builder.withApiKey(connection.getApiKey());
		}
		return new QdrantClient(builder.build());
	}

	/** Ollama API with its own connect and read timeouts. */
	@Bean
	public OllamaApi ollamaApi(OllamaConnectionDetails connection, RestClient.Builder restClientBuilder,
			WebClient.Builder webClientBuilder, ClientHttpRequestFactoryBuilder<?> factoryBuilder,
			HttpClientSettings settings, @Value("${ollama.connect-timeout}") Duration connectTimeout,
			@Value("${ollama.read-timeout}") Duration readTimeout) {
		String url = UrlCheck.checkedUrl("OLLAMA_URL (spring.ai.ollama.base-url)", "http://localhost:2506",
				connection.getBaseUrl());
		return OllamaApi.builder()
				.baseUrl(url)
				.restClientBuilder(restClientBuilder.requestFactory(
						factoryBuilder.build(settings.withTimeouts(connectTimeout, readTimeout))))
				.webClientBuilder(webClientBuilder)
				.build();
	}

}

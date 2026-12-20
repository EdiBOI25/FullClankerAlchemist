package fullclanker.alchemist.config;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.grpc.Status;
import io.qdrant.client.QdrantClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaApi.EmbeddingsRequest;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantConnectionDetails;
import org.springframework.ai.vectorstore.qdrant.autoconfigure.QdrantVectorStoreProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class VectorStoreClientConfigTest {

	private static final String EMBED_ANSWER = "{\"model\":\"all-minilm\",\"embeddings\":[[0.1,0.2]]}";

	private final HttpServer server = startServer();

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	@ParameterizedTest
	@ValueSource(strings = {"http://localhost:2506", "http://ollama:11434", "https://ollama.example.com"})
	void validOllamaUrlIsAccepted(String url) {
		assertThat(ollamaApi(url, HttpClientSettings.defaults(), Duration.ofSeconds(10))).isNotNull();
	}

	@ParameterizedTest
	@ValueSource(strings = {"localhost:2506", "ftp://ollama", "http://", "http://my_host:2506", "/api", " "})
	void invalidOllamaUrlStopsStartup(String url) {
		assertThatThrownBy(() -> ollamaApi(url, HttpClientSettings.defaults(), Duration.ofSeconds(10)))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("OLLAMA_URL (spring.ai.ollama.base-url) must look like http://localhost:2506, got '" + url + "'");
	}

	@Test
	void ollamaCallsGoToTheConfiguredUrl() {
		server.createContext("/api/embed", exchange -> answer(exchange, EMBED_ANSWER));

		var response = ollamaApi(serverUrl(), HttpClientSettings.defaults(), Duration.ofSeconds(5))
				.embed(new EmbeddingsRequest("all-minilm", "fire: hot"));

		assertThat(response.embeddings()).containsExactly(new float[] {0.1f, 0.2f});
	}

	@Test
	void slowOllamaTimesOutEvenWhenTheGlobalReadTimeoutIsLonger() {
		server.createContext("/api/embed", exchange -> {
			sleep(Duration.ofSeconds(2));
			answer(exchange, EMBED_ANSWER);
		});
		HttpClientSettings global = HttpClientSettings.defaults().withReadTimeout(Duration.ofSeconds(10));
		OllamaApi ollama = ollamaApi(serverUrl(), global, Duration.ofMillis(200));

		assertThatThrownBy(() -> ollama.embed(new EmbeddingsRequest("all-minilm", "fire: hot")))
				.isInstanceOf(ResourceAccessException.class)
				.hasRootCauseInstanceOf(HttpTimeoutException.class);
	}

	@Test
	void ollamaKeepsTheGlobalClientSettings() {
		AtomicInteger followed = new AtomicInteger();
		server.createContext("/api/embed", exchange -> {
			exchange.getResponseHeaders().add("Location", "/elsewhere");
			exchange.sendResponseHeaders(302, -1);
			exchange.close();
		});
		server.createContext("/elsewhere", exchange -> {
			followed.incrementAndGet();
			answer(exchange, EMBED_ANSWER);
		});
		HttpClientSettings global = HttpClientSettings.defaults().withRedirects(HttpRedirects.DONT_FOLLOW);
		OllamaApi ollama = ollamaApi(serverUrl(), global, Duration.ofSeconds(5));

		assertThatThrownBy(() -> ollama.embed(new EmbeddingsRequest("all-minilm", "fire: hot")));
		assertThat(followed).hasValue(0);
	}

	@ParameterizedTest
	@ValueSource(ints = {0, -1, 65536})
	void qdrantPortOutsideTheRangeStopsStartup(int port) {
		assertThatThrownBy(() -> qdrantClient(port, Duration.ofSeconds(2)))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("QDRANT_PORT (spring.ai.vectorstore.qdrant.port) must be between 1 and 65535, got " + port);
	}

	@ParameterizedTest
	@ValueSource(ints = {1, 65535})
	void qdrantPortInTheRangeIsAccepted(int port) {
		try (QdrantClient client = qdrantClient(port, Duration.ofSeconds(2))) {
			assertThat(client).isNotNull();
		}
	}

	@Test
	void qdrantClientIsBuiltWithoutCallingQdrant() throws IOException {
		try (ServerSocket silent = new ServerSocket(0)) {
			QdrantClient client = assertTimeoutPreemptively(Duration.ofSeconds(2),
					() -> qdrantClient(silent.getLocalPort(), Duration.ofSeconds(2)));
			client.close();
		}
	}

	@Test
	void hangingQdrantCallFailsAtTheTimeout() throws IOException {
		try (ServerSocket silent = new ServerSocket(0)) {
			assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
				try (QdrantClient client = qdrantClient(silent.getLocalPort(), Duration.ofMillis(300))) {
					assertThatThrownBy(() -> client.listCollectionsAsync().get())
							.isInstanceOf(ExecutionException.class)
							.satisfies(e -> assertThat(Status.fromThrowable(e).getCode())
									.isEqualTo(Status.Code.DEADLINE_EXCEEDED));
				}
			});
		}
	}

	private static QdrantClient qdrantClient(int port, Duration timeout) {
		QdrantConnectionDetails connection = new QdrantConnectionDetails() {

			@Override
			public String getHost() {
				return "localhost";
			}

			@Override
			public int getPort() {
				return port;
			}

			@Override
			public String getApiKey() {
				return null;
			}

		};
		return new VectorStoreClientConfig().qdrantClient(connection, new QdrantVectorStoreProperties(), timeout);
	}

	private static OllamaApi ollamaApi(String url, HttpClientSettings globalSettings, Duration readTimeout) {
		return new VectorStoreClientConfig().ollamaApi(() -> url, RestClient.builder(), WebClient.builder(),
				ClientHttpRequestFactoryBuilder.jdk(), globalSettings, Duration.ofSeconds(5), readTimeout);
	}

	private String serverUrl() {
		return "http://localhost:" + server.getAddress().getPort();
	}

	private static HttpServer startServer() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
			server.start();
			return server;
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void answer(HttpExchange exchange, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(200, bytes.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(bytes);
		}
	}

	private static void sleep(Duration duration) {
		try {
			Thread.sleep(duration);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

}

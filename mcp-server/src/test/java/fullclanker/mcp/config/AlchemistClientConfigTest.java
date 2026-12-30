package fullclanker.mcp.config;

import brave.handler.MutableSpan;
import brave.handler.SpanHandler;
import brave.propagation.TraceContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Both clients as Spring builds them, over real HTTP to a fake alchemist-service. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
		"alchemist-service.read-timeout=2s", "alchemist-service.login-timeout=500ms", "spring.http.clients.read-timeout=10s"})
class AlchemistClientConfigTest {

	private static final String TOOLS = "alchemistClient";
	private static final String LOGIN = "alchemistLoginClient";

	private static final List<String> requests = new CopyOnWriteArrayList<>();
	private static final List<String> traceParents = new CopyOnWriteArrayList<>();
	private static final List<String> finishedSpans = new CopyOnWriteArrayList<>();
	private static final CountDownLatch testsDone = new CountDownLatch(1);
	private static final HttpServer server = startServer();

	@Autowired
	private Map<String, RestClient> clients;

	@Autowired
	private HttpClientSettings settings;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("alchemist-service.url", AlchemistClientConfigTest::url);
	}

	@BeforeEach
	void forgetEarlierCalls() {
		requests.clear();
		traceParents.clear();
		finishedSpans.clear();
	}

	@AfterAll
	static void stopServer() {
		testsDone.countDown();
		server.stop(0);
	}

	@Test
	void connectTimeoutReachesTheClients() {
		assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
	}

	@Test
	void onlyTheLoginCheckGivesUpOnAnAnswerWithinTheToolsTimeout() {
		assertThat(get(TOOLS, "/slow")).isEqualTo("[]");
		assertTimesOut(LOGIN, "/slow");
	}

	@ParameterizedTest
	@ValueSource(strings = {TOOLS, LOGIN})
	void timeoutIsNotRetried(String client) {
		assertTimesOut(client, "/hanging");

		assertThat(requests).containsExactly("/hanging");
	}

	@ParameterizedTest
	@ValueSource(strings = {TOOLS, LOGIN})
	void redirectIsNotFollowed(String client) {
		var response = clients.get(client).get().uri("/moved").retrieve().toEntity(String.class);

		assertThat(response.getStatusCode().value()).isEqualTo(302);
		assertThat(requests).containsExactly("/moved");
	}

	@ParameterizedTest
	@ValueSource(strings = {TOOLS, LOGIN})
	void callWithoutAnIncomingTraceStartsASampledOne(String client) {
		get(client, "/items");

		assertThat(traceParents).singleElement().asString().matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
	}

	@ParameterizedTest
	@ValueSource(strings = {TOOLS, LOGIN})
	void spanOfASuccessLeavesOutTheQuery(String client) {
		get(client, "/items?scope=mine&tag=hot");

		assertThat(requests).containsExactly("/items?scope=mine&tag=hot");
		assertSpanWithoutQuery("/items");
	}

	@ParameterizedTest
	@ValueSource(strings = {TOOLS, LOGIN})
	void spanOfATimeoutLeavesOutTheQuery(String client) {
		assertTimesOut(client, "/hanging?scope=mine&tag=hot");

		assertSpanWithoutQuery("/hanging");
		assertThat(finishedSpans.getFirst()).contains("\"error\":\"I/O error on GET request");
	}

	private String get(String client, String uri) {
		return clients.get(client).get().uri(uri).retrieve().body(String.class);
	}

	private void assertTimesOut(String client, String uri) {
		assertThatThrownBy(() -> get(client, uri))
				.isInstanceOf(ResourceAccessException.class)
				.hasRootCauseInstanceOf(HttpTimeoutException.class);
	}

	private static void assertSpanWithoutQuery(String path) {
		assertThat(finishedSpans).singleElement().asString()
				.contains("\"http.url\":\"" + url() + path + "\"", "\"uri\":\"" + path + "\"")
				.doesNotContain("scope", "hot");
	}

	private static String url() {
		return "http://localhost:" + server.getAddress().getPort();
	}

	private static HttpServer startServer() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
			server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
			server.createContext("/items", exchange -> answer(exchange, Duration.ZERO));
			server.createContext("/slow", exchange -> answer(exchange, Duration.ofSeconds(1)));
			server.createContext("/hanging", exchange -> answer(exchange, Duration.ofSeconds(30)));
			server.createContext("/moved", exchange -> {
				exchange.getResponseHeaders().add("Location", "/items");
				record(exchange);
				exchange.sendResponseHeaders(302, -1);
				exchange.close();
			});
			server.start();
			return server;
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Answers after the delay, or as soon as the tests are done. */
	private static void answer(HttpExchange exchange, Duration delay) throws IOException {
		record(exchange);
		try {
			testsDone.await(delay.toMillis(), TimeUnit.MILLISECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(200, body.length);
		try (OutputStream output = exchange.getResponseBody()) {
			output.write(body);
		}
	}

	private static void record(HttpExchange exchange) {
		requests.add(exchange.getRequestURI().toString());
		traceParents.add(exchange.getRequestHeaders().getFirst("traceparent"));
	}

	@TestConfiguration
	static class SpanRecorder {

		/** Keeps each finished span as JSON, with every tag and the error. */
		@Bean
		SpanHandler spanRecorder() {
			return new SpanHandler() {
				@Override
				public boolean end(TraceContext context, MutableSpan span, Cause cause) {
					finishedSpans.add(span.toString());
					return true;
				}
			};
		}

	}

}

package fullclanker.alchemist.config;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fullclanker.alchemist.TestPlayer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** A streamed chat over real HTTP, with a fake ai-service that records the trace it receives. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StreamTracingTest {

	private static final AtomicReference<String> traceParent = new AtomicReference<>();
	private static final HttpServer server = startServer();

	@TempDir
	static Path temporaryDirectory;

	@LocalServerPort
	private int port;

	@MockitoBean
	private ChatModel chatModel;

	@BeforeAll
	static void start() {
		server.start();
	}

	@AfterAll
	static void stop() {
		server.stop(0);
	}

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("ai-service.url", () -> "http://localhost:" + server.getAddress().getPort());
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("stream-tracing.db") + "?foreign_keys=true");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void streamedCombineContinuesTheIncomingTrace(CapturedOutput output) throws Exception {
		String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
		when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(response(AssistantMessage.builder().content("")
						.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "combine", "{\"a\":\"fire\",\"b\":\"water\"}")))
						.build())))
				.thenReturn(Flux.just(response(AssistantMessage.builder().content("You made Steam!").build())));

		HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat"))
						.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(TestPlayer.USERNAME))
						.header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
						.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
						.header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
						.timeout(Duration.ofSeconds(10))
						.POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"combine fire and water\"}"))
						.build(),
				HttpResponse.BodyHandlers.ofString());

		assertThat(response.body()).contains("event:combined", "event:done");
		assertThat(traceParent.get()).startsWith("00-" + traceId + "-");
		assertThat(output.getOut().lines().filter(line -> line.contains("Chat message from player")))
				.singleElement().asString().contains(traceId);
	}

	private static ChatResponse response(AssistantMessage message) {
		return new ChatResponse(List.of(new Generation(message)));
	}

	private static HttpServer startServer() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
			server.createContext("/generate", StreamTracingTest::answer);
			return server;
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void answer(HttpExchange exchange) throws IOException {
		traceParent.set(exchange.getRequestHeaders().getFirst("traceparent"));
		byte[] body = "{\"name\": \"Steam\", \"emoji\": \"💨\", \"tags\": [\"gas\"]}".getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(200, body.length);
		try (OutputStream output = exchange.getResponseBody()) {
			output.write(body);
		}
	}

}

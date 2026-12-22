package fullclanker.ai.service;

import com.sun.net.httpserver.HttpServer;
import fullclanker.ai.dto.GeneratedItem;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.client.ChatClient;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The generator with the real Anthropic model against a fake Claude API. */
class ChatClientItemGeneratorAnthropicTest {

	private final AtomicInteger requests = new AtomicInteger();

	private HttpServer claude;

	@BeforeEach
	void startClaude() throws IOException {
		claude = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		claude.start();
	}

	@AfterEach
	void stopClaude() {
		claude.stop(0);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"""
			{"type": "thinking", "thinking": "", "signature": "sig-1"}""",
			"""
			{"type": "redacted_thinking", "data": "redacted-1"}"""})
	void thinkingBeforeTheItemStillGivesTheItemInOneRequest(String thinkingBlock) {
		claudeReplies(thinkingBlock, """
				{"type": "text", "text": "{\\"name\\": \\"Steam\\", \\"emoji\\": \\"💨\\", \\"tags\\": [\\"gas\\"]}"}""");

		GeneratedItem item = generator().generate("fire", "water", List.of());

		assertThat(item).isEqualTo(new GeneratedItem("Steam", "💨", List.of("gas")));
		assertThat(requests).hasValue(1);
	}

	private ChatClientItemGenerator generator() {
		AnthropicChatModel model = AnthropicChatModel.builder()
				.options(AnthropicChatOptions.builder()
						.baseUrl("http://localhost:" + claude.getAddress().getPort())
						.apiKey("test-key")
						.model("claude-haiku-5-5")
						.maxRetries(0)
						.build())
				.build();
		return new ChatClientItemGenerator(ChatClient.builder(model),
				Validation.buildDefaultValidatorFactory().getValidator());
	}

	private void claudeReplies(String... contentBlocks) {
		byte[] body = """
				{"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-haiku-5-5",
				 "content": [%s], "stop_reason": "end_turn", "stop_sequence": null,
				 "usage": {"input_tokens": 1, "output_tokens": 1}}
				""".formatted(String.join(", ", contentBlocks)).getBytes(StandardCharsets.UTF_8);
		claude.createContext("/v1/messages", exchange -> {
			requests.incrementAndGet();
			exchange.getRequestBody().readAllBytes();
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
	}

}

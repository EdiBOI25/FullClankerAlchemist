package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.ChatRequest;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
public class ChatController {

	private static final Logger log = LoggerFactory.getLogger(ChatController.class);

	private static final Resource SYSTEM_PROMPT = new ClassPathResource("prompts/chat-system.st");

	private final ChatClient chat;

	private final GameTools gameTools;

	public ChatController(ChatClient.Builder builder, GameTools gameTools) {
		this.chat = builder.build();
		this.gameTools = gameTools;
	}

	@PostMapping("/chat")
	public ChatReply chat(@AuthenticationPrincipal UserDetails user, @Valid @RequestBody ChatRequest request) {
		Tone tone = Tone.from(request.tone());
		ChatTurn turn = new ChatTurn(user.getUsername());
		long started = System.nanoTime();
		boolean ok = false;
		try {
			String reply = ask(request.message(), tone, turn);
			ok = true;
			return new ChatReply(reply, turn.combined());
		} finally {
			log.info("Chat message from {} (tone={}, toolCalls={}, combined={}, outcome={}, duration={} ms)",
					turn.username(), tone, turn.toolCalls(), !turn.combined().isEmpty(), ok ? "ok" : "failed",
					Duration.ofNanos(System.nanoTime() - started).toMillis());
		}
	}

	/** A failed or empty model call becomes a 502; a tool's own failure stays as it is (500), since the model didn't cause it. */
	private String ask(String message, Tone tone, ChatTurn turn) {
		ChatResponse response;
		try {
			response = chat.prompt()
					.system(system -> system.text(SYSTEM_PROMPT).param("tone", tone.name()))
					.user(message)
					.tools(gameTools)
					.toolContext(turn.toolContext())
					.call()
					.chatResponse();
		} catch (ToolExecutionException exception) {
			throw exception;
		} catch (RuntimeException exception) {
			throw new ChatFailedException("Chat model failed, try again later", exception);
		}
		Generation result = response == null ? null : response.getResult();
		if (result != null && ToolCallLimitExceededException.FINISH_REASON.equals(result.getMetadata().getFinishReason())) {
			throw new ChatFailedException("Chat model made too many tool calls, try again later");
		}
		String reply = result == null ? null : result.getOutput().getText();
		if (reply == null || reply.isBlank()) {
			throw new ChatFailedException("Chat model returned no reply, try again later");
		}
		return reply;
	}

}

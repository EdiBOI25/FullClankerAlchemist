package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.ChatRequest;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import fullclanker.alchemist.domain.port.in.FindUsers;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;

@RestController
public class ChatController {

	private static final Logger log = LoggerFactory.getLogger(ChatController.class);

	private static final Resource SYSTEM_PROMPT = new ClassPathResource("prompts/chat-system.st");

	/** The finish reason Spring AI reports when a reply stops at the output token cap: Gemini's MAX_TOKENS or Anthropic's max_tokens. */
	private static final String OUTPUT_TOKEN_CAP_REASON = "max_tokens";

	private final ChatClient chat;

	private final GameTools gameTools;

	private final FindUsers users;

	private final ChatMemory memory;

	public ChatController(ChatClient.Builder builder, GameTools gameTools, FindUsers users, ChatMemory memory) {
		this.chat = builder.build();
		this.gameTools = gameTools;
		this.users = users;
		this.memory = memory;
	}

	@PostMapping("/chat")
	public ChatReply chat(@AuthenticationPrincipal UserDetails user, @Valid @RequestBody ChatRequest request) {
		Tone tone = Tone.from(request.tone());
		String conversation = String.valueOf(users.idOf(user.getUsername()));
		ChatTurn turn = new ChatTurn(user.getUsername());
		long started = System.nanoTime();
		boolean ok = false;
		try {
			List<Message> history = memory.get(conversation);
			String reply = ask(history, request.message(), tone, turn);
			memory.add(conversation, List.of(new UserMessage(request.message()), new AssistantMessage(reply)));
			ok = true;
			return new ChatReply(reply, turn.combined());
		} finally {
			log.info("Chat message from {} (tone={}, toolCalls={}, refusedToolCalls={}, combineRan={}, outcome={}, duration={} ms)",
					turn.username(), tone, turn.toolCalls(), turn.refusedToolCalls(), turn.combineRan(),
					ok ? "ok" : "failed", Duration.ofNanos(System.nanoTime() - started).toMillis());
		}
	}

	@DeleteMapping("/chat")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void clear(@AuthenticationPrincipal UserDetails user) {
		memory.clear(String.valueOf(users.idOf(user.getUsername())));
		log.info("Chat memory cleared for {}", user.getUsername());
	}

	/**
	 * A failed or empty model call becomes a 502 that still carries the message's combines; a tool's own failure stays
	 * as it is (500), since the model didn't cause it. A reply cut off by the output token cap is still returned.
	 */
	private String ask(List<Message> history, String message, Tone tone, ChatTurn turn) {
		ChatResponse response;
		try {
			response = chat.prompt()
					.system(system -> system.text(SYSTEM_PROMPT).param("tone", tone.name()))
					.messages(history)
					.user(message)
					.tools(gameTools)
					.toolContext(turn.toolContext())
					.call()
					.chatResponse();
		} catch (ToolExecutionException exception) {
			throw exception;
		} catch (RuntimeException exception) {
			throw new ChatFailedException("Chat model failed, try again later", turn.combined(), exception);
		}
		Generation result = response == null ? null : response.getResult();
		String finishReason = result == null ? null : result.getMetadata().getFinishReason();
		if (ToolCallLimitExceededException.FINISH_REASON.equals(finishReason)) {
			throw new ChatFailedException("Chat model made too many tool calls, try again later", turn.combined());
		}
		if (OUTPUT_TOKEN_CAP_REASON.equalsIgnoreCase(finishReason)) {
			log.warn("Chat reply hit the output token cap (finishReason={})", finishReason);
		}
		String reply = result == null ? null : result.getOutput().getText();
		if (reply == null || reply.isBlank()) {
			throw new ChatFailedException("Chat model returned no reply, try again later", turn.combined());
		}
		return reply;
	}

}

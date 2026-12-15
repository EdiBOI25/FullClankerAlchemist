package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.ChatRequest;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatBusyException;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.FindUserId;
import fullclanker.alchemist.domain.port.in.ForgetChat;
import fullclanker.alchemist.domain.port.in.RememberChat;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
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
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@RestController
public class ChatController {

	private static final Logger log = LoggerFactory.getLogger(ChatController.class);

	private static final Resource SYSTEM_PROMPT = new ClassPathResource("prompts/chat-system.st");

	/** The finish reason Spring AI reports when a reply stops at the output token cap: Gemini's MAX_TOKENS or Anthropic's max_tokens. */
	private static final String OUTPUT_TOKEN_CAP_REASON = "max_tokens";

	/** Anthropic metadata key on a thinking generation. */
	private static final String ANTHROPIC_THINKING = "signature";

	/** Anthropic metadata key on a redacted thinking generation. */
	private static final String ANTHROPIC_REDACTED_THINKING = "data";

	/** Gemini metadata flag on a thought generation. */
	private static final String GEMINI_THOUGHT = "isThought";

	private final ChatClient chat;

	private final GameTools gameTools;

	private final FindUserId users;

	private final FindChatHistory findHistory;

	private final RememberChat rememberChat;

	private final ForgetChat forgetChat;

	/** Ids of users with a chat request running. */
	private final Set<Long> busy = ConcurrentHashMap.newKeySet();

	public ChatController(ChatClient.Builder builder, GameTools gameTools, FindUserId users, FindChatHistory findHistory,
			RememberChat rememberChat, ForgetChat forgetChat) {
		this.chat = builder.build();
		this.gameTools = gameTools;
		this.users = users;
		this.findHistory = findHistory;
		this.rememberChat = rememberChat;
		this.forgetChat = forgetChat;
	}

	@PostMapping("/chat")
	public ChatReply chat(@AuthenticationPrincipal UserDetails user, @Valid @RequestBody ChatRequest request) {
		Tone tone = Tone.from(request.tone());
		long userId = users.idOf(user.getUsername());
		ChatTurn turn = new ChatTurn(user.getUsername());
		long started = System.nanoTime();
		boolean ok = false;
		lock(userId);
		try {
			List<Message> history = toMessages(findHistory.historyOf(user.getUsername()));
			String reply = ask(history, request.message(), tone, turn);
			rememberChat.remember(user.getUsername(), request.message(), reply);
			ok = true;
			return new ChatReply(reply, turn.combined());
		} finally {
			busy.remove(userId);
			log.info("Chat message from {} (tone={}, toolCalls={}, refusedToolCalls={}, combineRan={}, outcome={}, duration={} ms)",
					turn.username(), tone, turn.toolCalls(), turn.refusedToolCalls(), turn.combineRan(),
					ok ? "ok" : "failed", Duration.ofNanos(System.nanoTime() - started).toMillis());
		}
	}

	@DeleteMapping("/chat")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void clear(@AuthenticationPrincipal UserDetails user) {
		long userId = users.idOf(user.getUsername());
		lock(userId);
		try {
			forgetChat.forget(user.getUsername());
		} finally {
			busy.remove(userId);
		}
		log.info("Chat memory cleared for {}", user.getUsername());
	}

	/** The stored entries as Spring AI messages for the model. */
	private static List<Message> toMessages(List<ChatEntry> entries) {
		return entries.stream()
				.map(entry -> switch (entry.role()) {
					case USER -> (Message) new UserMessage(entry.content());
					case ASSISTANT -> new AssistantMessage(entry.content());
				})
				.toList();
	}

	/** Marks the user's chat busy, or throws if it already is. */
	private void lock(long userId) {
		if (!busy.add(userId)) {
			throw new ChatBusyException();
		}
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
		List<Generation> generations = response == null ? List.of() : response.getResults();
		List<String> finishReasons = generations.stream().map(generation -> generation.getMetadata().getFinishReason()).toList();
		if (finishReasons.contains(ToolCallLimitExceededException.FINISH_REASON)) {
			throw new ChatFailedException("Chat model made too many tool calls, try again later", turn.combined());
		}
		finishReasons.stream().filter(OUTPUT_TOKEN_CAP_REASON::equalsIgnoreCase).findFirst()
				.ifPresent(reason -> log.warn("Chat reply hit the output token cap (finishReason={})", reason));
		String reply = generations.stream()
				.filter(generation -> !isThinking(generation))
				.map(generation -> generation.getOutput().getText())
				.filter(Objects::nonNull)
				.collect(Collectors.joining());
		if (reply.isBlank()) {
			throw new ChatFailedException("Chat model returned no reply, try again later", turn.combined());
		}
		return reply;
	}

	/** Whether the generation is the model's thinking, not its reply. */
	private static boolean isThinking(Generation generation) {
		Map<String, Object> metadata = generation.getOutput().getMetadata();
		return metadata.containsKey(ANTHROPIC_THINKING) || metadata.containsKey(ANTHROPIC_REDACTED_THINKING)
				|| Boolean.TRUE.equals(metadata.get(GEMINI_THOUGHT));
	}

}

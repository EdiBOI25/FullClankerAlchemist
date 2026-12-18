package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import fullclanker.alchemist.domain.exception.ChatToolFailedException;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.out.ChatAssistant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Asks the chat model through Spring AI's ChatClient, with the game's tools. */
public class ChatClientAssistant implements ChatAssistant {

	private static final Logger log = LoggerFactory.getLogger(ChatClientAssistant.class);

	private static final Resource SYSTEM_PROMPT = new ClassPathResource("prompts/chat-system.st");

	/** The finish reason Spring AI reports when a reply stops at the output token cap: Gemini's MAX_TOKENS or Anthropic's max_tokens. */
	private static final String OUTPUT_TOKEN_CAP_REASON = "max_tokens";

	private final ChatClient chat;

	private final List<ToolCallback> tools;

	public ChatClientAssistant(ChatClient chat, List<ToolCallback> tools) {
		this.chat = chat;
		this.tools = List.copyOf(tools);
	}

	@Override
	public String reply(List<ChatEntry> history, String message, Tone tone, ChatTurn turn) {
		ChatResponse response;
		try {
			response = prompt(history, message, tone, turn)
					.call()
					.chatResponse();
		} catch (ToolExecutionException exception) {
			throw new ChatToolFailedException(exception);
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
				.map(generation -> generation.getOutput().getText())
				.filter(Objects::nonNull)
				.collect(Collectors.joining());
		if (reply.isBlank()) {
			throw new ChatFailedException("Chat model returned no reply, try again later", turn.combined());
		}
		return reply;
	}

	@Override
	public Flux<String> stream(List<ChatEntry> history, String message, Tone tone, ChatTurn turn) {
		return Flux.defer(() -> prompt(history, message, tone, turn).stream().chatResponse())
				.subscribeOn(Schedulers.boundedElastic())
				.flatMapIterable(ChatResponse::getResults)
				.<String>handle((generation, sink) -> {
					String finishReason = generation.getMetadata().getFinishReason();
					if (ToolCallLimitExceededException.FINISH_REASON.equals(finishReason)) {
						sink.error(new ChatFailedException("Chat model made too many tool calls, try again later", turn.combined()));
						return;
					}
					warnIfCut(finishReason);
					String text = generation.getOutput().getText();
					if (text != null && !text.isEmpty()) {
						sink.next(text);
					}
				})
				.onErrorMap(failure -> !(failure instanceof ChatFailedException), failure -> failure instanceof ToolExecutionException toolFailure
						? new ChatToolFailedException(toolFailure)
						: new ChatFailedException("Chat model failed, try again later", turn.combined(), failure));
	}

	/** Warns when a reply stopped at the output token cap. */
	private static void warnIfCut(String finishReason) {
		if (OUTPUT_TOKEN_CAP_REASON.equalsIgnoreCase(finishReason)) {
			log.warn("Chat reply hit the output token cap (finishReason={})", finishReason);
		}
	}

	/** The system prompt, the history, the message and the tools, ready to send. */
	private ChatClient.ChatClientRequestSpec prompt(List<ChatEntry> history, String message, Tone tone, ChatTurn turn) {
		return chat.prompt()
				.system(system -> system.text(SYSTEM_PROMPT).param("tone", tone.name()).param("username", turn.username()))
				.messages(toMessages(history))
				.user(message)
				.toolCallbacks(tools)
				.toolContext(Map.of(ChatTurn.CONTEXT_KEY, turn));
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

}

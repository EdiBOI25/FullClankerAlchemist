package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.ChatRequest;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import jakarta.validation.Valid;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChatController {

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
		String reply = ask(request.message(), tone, turn);
		return new ChatReply(reply, turn.combined());
	}

	/** A failed or empty model call becomes a 502; a tool's own failure stays as it is (500), since the model didn't cause it. */
	private String ask(String message, Tone tone, ChatTurn turn) {
		String reply;
		try {
			reply = chat.prompt()
					.system(system -> system.text(SYSTEM_PROMPT).param("tone", tone.name()))
					.user(message)
					.tools(gameTools)
					.toolContext(turn.toolContext())
					.call()
					.content();
		} catch (ToolExecutionException exception) {
			throw exception;
		} catch (RuntimeException exception) {
			throw new ChatFailedException("Chat model failed, try again later", exception);
		}
		if (reply == null || reply.isBlank()) {
			throw new ChatFailedException("Chat model returned no reply, try again later");
		}
		return reply;
	}

}

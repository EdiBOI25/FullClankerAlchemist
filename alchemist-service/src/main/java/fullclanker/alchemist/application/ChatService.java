package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.RememberChat;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import fullclanker.alchemist.domain.port.out.ChatAssistant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class ChatService implements SendChatMessage {

	private static final Logger log = LoggerFactory.getLogger(ChatService.class);

	private final FindChatHistory findHistory;

	private final RememberChat rememberChat;

	private final ChatAssistant assistant;

	public ChatService(FindChatHistory findHistory, RememberChat rememberChat, ChatAssistant assistant) {
		this.findHistory = findHistory;
		this.rememberChat = rememberChat;
		this.assistant = assistant;
	}

	@Override
	public ChatReply send(String username, String message, Tone tone) {
		ChatTurn turn = new ChatTurn(username);
		long started = System.nanoTime();
		boolean ok = false;
		try {
			String reply = assistant.reply(findHistory.historyOf(username), message, tone, turn);
			rememberChat.remember(username, message, reply);
			ok = true;
			return new ChatReply(reply, turn.combined());
		} finally {
			log.info("Chat message from {} (tone={}, toolCalls={}, refusedToolCalls={}, combineRan={}, outcome={}, duration={} ms)",
					turn.username(), tone, turn.toolCalls(), turn.refusedToolCalls(), turn.combineRan(),
					ok ? "ok" : "failed", Duration.ofNanos(System.nanoTime() - started).toMillis());
		}
	}

}

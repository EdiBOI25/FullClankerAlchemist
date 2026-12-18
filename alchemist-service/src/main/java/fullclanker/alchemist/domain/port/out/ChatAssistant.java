package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.model.ChatTurn;
import reactor.core.publisher.Flux;

import java.util.List;

public interface ChatAssistant {

	/** The model's reply to the message, after the history; tools act through the turn. */
	String reply(List<ChatEntry> history, String message, Tone tone, ChatTurn turn);

	/** The model's reply text as it's written, after the history. */
	Flux<String> stream(List<ChatEntry> history, String message, Tone tone, ChatTurn turn);

}

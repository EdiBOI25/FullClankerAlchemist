package fullclanker.alchemist.domain.port.in;

import fullclanker.alchemist.domain.dto.ChatEvent;
import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.Tone;
import reactor.core.publisher.Flux;

public interface SendChatMessage {

	/** Answers the user's message in the tone, remembering the exchange. */
	ChatReply send(String username, String message, Tone tone);

	/** Streams the answer as it's written, remembering the exchange once it completes. Reads the history once, when called. */
	Flux<ChatEvent> stream(String username, String message, Tone tone);

}

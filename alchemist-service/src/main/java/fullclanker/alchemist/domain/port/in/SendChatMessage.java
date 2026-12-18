package fullclanker.alchemist.domain.port.in;

import fullclanker.alchemist.domain.dto.ChatEvent;
import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.Tone;
import reactor.core.publisher.Flux;

public interface SendChatMessage {

	/** Answers the user's message in the tone, remembering the exchange. */
	ChatReply send(String username, String message, Tone tone);

	/** Streams and remembers the answer; reads the history when called. */
	Flux<ChatEvent> stream(String username, String message, Tone tone);

}

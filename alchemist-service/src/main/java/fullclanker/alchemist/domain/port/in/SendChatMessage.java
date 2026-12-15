package fullclanker.alchemist.domain.port.in;

import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.Tone;

public interface SendChatMessage {

	/** Answers the user's message in the tone, remembering the exchange. */
	ChatReply send(String username, String message, Tone tone);

}

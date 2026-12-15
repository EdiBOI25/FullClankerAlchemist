package fullclanker.alchemist.domain.exception;

/** The user already has a chat request running. */
public class ChatBusyException extends RuntimeException {

	public ChatBusyException() {
		super("Another chat request of yours is still running; try again when it finishes.");
	}

}

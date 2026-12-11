package fullclanker.alchemist.domain.exception;

public class ChatFailedException extends RuntimeException {

	public ChatFailedException(String message) {
		super(message);
	}

	public ChatFailedException(String message, Throwable cause) {
		super(message, cause);
	}

}

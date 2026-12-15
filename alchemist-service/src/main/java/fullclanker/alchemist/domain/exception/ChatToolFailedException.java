package fullclanker.alchemist.domain.exception;

/** A chat tool failed in a way the model can't fix. */
public class ChatToolFailedException extends RuntimeException {

	public ChatToolFailedException(Throwable cause) {
		super(cause.getMessage(), cause);
	}

}

package fullclanker.mcp.exception;

/** Bad tool input; the message goes to the client. */
public class InvalidToolInputException extends RuntimeException {

	public InvalidToolInputException(String message) {
		super(message);
	}

}

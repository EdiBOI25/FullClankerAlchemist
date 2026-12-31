package fullclanker.mcp.tool;

/** Bad tool input; the message goes to the client. */
class InvalidToolInputException extends RuntimeException {

	InvalidToolInputException(String message) {
		super(message);
	}

}

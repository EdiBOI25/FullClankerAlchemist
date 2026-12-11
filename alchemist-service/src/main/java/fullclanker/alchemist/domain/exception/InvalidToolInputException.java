package fullclanker.alchemist.domain.exception;

/** A chat tool input the model can fix, such as a blank item name; the tool sends the message back to the model. */
public class InvalidToolInputException extends RuntimeException {

	public InvalidToolInputException(String message) {
		super(message);
	}

}

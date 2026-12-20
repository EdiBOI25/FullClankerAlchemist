package fullclanker.alchemist.domain.exception;

public class ItemSearchUnavailableException extends RuntimeException {

	public ItemSearchUnavailableException(String message) {
		super(message);
	}

	public ItemSearchUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}

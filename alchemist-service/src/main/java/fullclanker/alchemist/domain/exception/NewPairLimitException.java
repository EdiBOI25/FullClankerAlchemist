package fullclanker.alchemist.domain.exception;

/** The user has reached today's limit of new pairs. */
public class NewPairLimitException extends RuntimeException {

	public NewPairLimitException(int limit) {
		super("You've used today's " + limit + " new combinations. "
				+ "Known pairs still work; the count resets at midnight UTC.");
	}

}

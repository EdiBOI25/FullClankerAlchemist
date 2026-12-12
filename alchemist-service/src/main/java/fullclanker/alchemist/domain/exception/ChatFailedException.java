package fullclanker.alchemist.domain.exception;

import fullclanker.alchemist.domain.dto.CombineResult;

import java.util.List;

public class ChatFailedException extends RuntimeException {

	private final List<CombineResult> combined;

	public ChatFailedException(String message, List<CombineResult> combined) {
		super(message);
		this.combined = List.copyOf(combined);
	}

	public ChatFailedException(String message, List<CombineResult> combined, Throwable cause) {
		super(message, cause);
		this.combined = List.copyOf(combined);
	}

	/** The results of the combines that succeeded before the message failed; empty when none did. */
	public List<CombineResult> combined() {
		return combined;
	}

}

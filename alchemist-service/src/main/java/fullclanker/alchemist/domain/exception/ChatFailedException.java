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

	/** The model call failed or timed out. */
	public static ChatFailedException modelFailed(List<CombineResult> combined, Throwable cause) {
		return new ChatFailedException("Chat model failed, try again later", combined, cause);
	}

	/** The message made more tool calls than allowed. */
	public static ChatFailedException tooManyToolCalls(List<CombineResult> combined) {
		return new ChatFailedException("Chat model made too many tool calls, try again later", combined);
	}

	/** The model's reply was blank. */
	public static ChatFailedException noReply(List<CombineResult> combined) {
		return new ChatFailedException("Chat model returned no reply, try again later", combined);
	}

	/** The results of the combines that succeeded before the message failed; empty when none did. */
	public List<CombineResult> combined() {
		return combined;
	}

}

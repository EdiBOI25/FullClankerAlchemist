package fullclanker.alchemist.adapter.in;

import java.util.Map;
import java.util.Objects;

/**
 * The tool state of one chat message: whose collection the tools act on and how many calls were made.
 * The chat endpoint creates one per message and passes {@link #toolContext()} to the chat client; the model never sees it.
 */
public final class ChatTurn {

	static final String CONTEXT_KEY = "chatTurn";

	static final int MAX_TOOL_CALLS = 5;

	private final String username;

	private int toolCalls;

	public ChatTurn(String username) {
		this.username = Objects.requireNonNull(username, "username");
	}

	public String username() {
		return username;
	}

	/** The calls counted so far; a call refused for the limit isn't counted. */
	public synchronized int toolCalls() {
		return toolCalls;
	}

	/** The tool context to give the chat client for this message. */
	public Map<String, Object> toolContext() {
		return Map.of(CONTEXT_KEY, this);
	}

	/** Counts a call, or returns false when the message has no calls left. */
	synchronized boolean tryCountToolCall() {
		if (toolCalls >= MAX_TOOL_CALLS) {
			return false;
		}
		toolCalls++;
		return true;
	}

}

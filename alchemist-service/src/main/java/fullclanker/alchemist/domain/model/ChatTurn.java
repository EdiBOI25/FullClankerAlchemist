package fullclanker.alchemist.domain.model;

import fullclanker.alchemist.domain.dto.CombineResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The tool state of one chat message: whose collection the tools act on and how many calls were made.
 * One is created per message and {@link #toolContext()} goes to the chat client; the model never sees it.
 */
public final class ChatTurn {

	public static final String CONTEXT_KEY = "chatTurn";

	/** {@code spring.ai.tools.limits.max-total-tool-calls} must stay above it, or Spring AI stops a message before this limit can answer the model. */
	public static final int MAX_TOOL_CALLS = 5;

	public static final int MAX_COMBINES = 1;

	private final String username;

	private int toolCalls;

	private int refusedToolCalls;

	private int combines;

	private final List<CombineResult> combined = new ArrayList<>();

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

	/** The calls refused because the message had no calls left. */
	public synchronized int refusedToolCalls() {
		return refusedToolCalls;
	}

	/** Whether a combine reached the game, whatever its outcome; a rejected name doesn't count. */
	public synchronized boolean combineRan() {
		return combines > 0;
	}

	/** The results of this message's successful combines, in order; empty when none succeeded. */
	public synchronized List<CombineResult> combined() {
		return List.copyOf(combined);
	}

	/** The tool context to give the chat client for this message. */
	public Map<String, Object> toolContext() {
		return Map.of(CONTEXT_KEY, this);
	}

	/** Counts a call, or returns false when the message has no calls left. */
	public synchronized boolean tryCountToolCall() {
		if (toolCalls >= MAX_TOOL_CALLS) {
			return false;
		}
		toolCalls++;
		return true;
	}

	public synchronized void countRefusedToolCall() {
		refusedToolCalls++;
	}

	/** Takes one of the message's combines, or returns false when none are left. */
	public synchronized boolean tryCountCombine() {
		if (combines >= MAX_COMBINES) {
			return false;
		}
		combines++;
		return true;
	}

	public synchronized void addCombined(CombineResult result) {
		combined.add(result);
	}

}

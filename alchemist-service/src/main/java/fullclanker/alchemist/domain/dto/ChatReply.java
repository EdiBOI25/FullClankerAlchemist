package fullclanker.alchemist.domain.dto;

import java.util.List;

/** The game master's reply and the results of the message's combines; {@code combined} is empty when nothing was combined. */
public record ChatReply(String reply, List<CombineResult> combined) {

	/** Leaves the reply text out, so logs never show it. */
	@Override
	public String toString() {
		return "ChatReply[combined=" + combined + "]";
	}

}

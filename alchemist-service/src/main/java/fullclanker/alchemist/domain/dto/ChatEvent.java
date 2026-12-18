package fullclanker.alchemist.domain.dto;

/** One event of a streamed chat reply. */
public sealed interface ChatEvent {

	/** A piece of the reply text. */
	record Token(String text) implements ChatEvent {

		/** The token without its text. */
		@Override
		public String toString() {
			return "Token[length=" + text.length() + "]";
		}

	}

}

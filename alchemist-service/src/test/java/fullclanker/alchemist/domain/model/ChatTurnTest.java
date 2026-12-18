package fullclanker.alchemist.domain.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatTurnTest {

	private final ChatTurn turn = new ChatTurn("player");

	@Test
	void finalReplyTextIsAllTheTextWhenNoToolRan() {
		turn.addReplyText("Hello, ");
		turn.addReplyText("alchemist!");

		assertThat(turn.finalReplyText()).isEqualTo("Hello, alchemist!");
	}

	@Test
	void aCountedToolCallStartsTheReplyTextOver() {
		turn.addReplyText("Let me combine those.");
		turn.tryCountToolCall();
		turn.addReplyText("You made ");
		turn.addReplyText("Steam!");

		assertThat(turn.finalReplyText()).isEqualTo("You made Steam!");
	}

	@Test
	void aRefusedToolCallAlsoStartsTheReplyTextOver() {
		turn.addReplyText("Let me look again.");
		turn.countRefusedToolCall();
		turn.addReplyText("You have fire and water.");

		assertThat(turn.finalReplyText()).isEqualTo("You have fire and water.");
	}

	@Test
	void finalReplyTextIsEmptyWhenAToolCallCameAfterTheLastText() {
		turn.addReplyText("Let me look.");
		turn.tryCountToolCall();

		assertThat(turn.finalReplyText()).isEmpty();
	}

	@Test
	void finalReplyTextIsEmptyBeforeAnyText() {
		assertThat(turn.finalReplyText()).isEmpty();
	}

}

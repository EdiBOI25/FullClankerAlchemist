package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.port.in.FindUserId;
import fullclanker.alchemist.domain.port.in.ForgetChat;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** {@code chat.stream.heartbeat} checked when the controller is built, so at startup. */
class ChatControllerHeartbeatTest {

	@ParameterizedTest
	@ValueSource(strings = {"PT0S", "PT-1S"})
	void zeroOrNegativeHeartbeatIsRejected(String heartbeat) {
		assertThatThrownBy(() -> controller(Duration.parse(heartbeat)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("chat.stream.heartbeat");
	}

	@Test
	void positiveHeartbeatIsAccepted() {
		assertThatCode(() -> controller(Duration.ofMillis(1))).doesNotThrowAnyException();
	}

	private static ChatController controller(Duration heartbeat) {
		return new ChatController(mock(SendChatMessage.class), mock(FindUserId.class), mock(ForgetChat.class),
				new ApiExceptionHandler(), heartbeat);
	}

}

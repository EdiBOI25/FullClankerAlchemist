package fullclanker.alchemist.domain.dto;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatEventTest {

	@Test
	void tokenTextIsLeftOutOfToString() {
		assertThat(new ChatEvent.Token("Fire meets water").toString()).doesNotContain("Fire meets water");
	}

}

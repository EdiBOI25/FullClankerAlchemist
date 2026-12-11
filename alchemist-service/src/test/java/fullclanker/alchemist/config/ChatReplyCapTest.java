package fullclanker.alchemist.config;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Chat replies are capped at 500 output tokens on both providers. */
class ChatReplyCapTest {

	@Nested
	@SpringBootTest
	class Gemini {

		@Autowired
		private ChatModel chatModel;

		@Test
		void capsRepliesAt500Tokens() {
			assertThat(chatModel).isInstanceOf(GoogleGenAiChatModel.class);
			assertThat(chatModel.getOptions().getMaxTokens()).isEqualTo(500);
		}

	}

	@Nested
	@SpringBootTest(properties = {"spring.ai.model.chat=anthropic", "spring.ai.anthropic.api-key=test-key"})
	class Anthropic {

		@Autowired
		private ChatModel chatModel;

		@Test
		void capsRepliesAt500Tokens() {
			assertThat(chatModel).isInstanceOf(AnthropicChatModel.class);
			assertThat(chatModel.getOptions().getMaxTokens()).isEqualTo(500);
		}

	}

}

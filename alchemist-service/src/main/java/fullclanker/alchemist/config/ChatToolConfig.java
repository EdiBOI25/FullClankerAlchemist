package fullclanker.alchemist.config;

import fullclanker.alchemist.adapter.in.GameTools;
import fullclanker.alchemist.adapter.out.ChatClientAssistant;
import fullclanker.alchemist.domain.port.out.ChatAssistant;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JacksonException;

import java.util.List;

@Configuration
public class ChatToolConfig {

	/** The chat model adapter, with GameTools as its tools. */
	@Bean
	ChatAssistant chatAssistant(ChatClient.Builder builder, GameTools gameTools) {
		return new ChatClientAssistant(builder.build(), List.of(ToolCallbacks.from(gameTools)));
	}

	/**
	 * Arguments the model sent that don't fit a tool's parameters (broken JSON, a string where a list belongs) go back to
	 * the model so it can fix them; any other exception thrown in a tool fails the request.
	 */
	@Bean
	ToolExecutionExceptionProcessor toolExecutionExceptionProcessor() {
		return exception -> {
			if (exception.getCause() instanceof JacksonException) {
				return "{\"error\":\"Invalid arguments for %s: send them as its parameters describe\"}"
						.formatted(exception.getToolDefinition().name());
			}
			throw exception;
		};
	}

}

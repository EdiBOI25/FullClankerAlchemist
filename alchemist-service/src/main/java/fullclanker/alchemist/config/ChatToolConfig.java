package fullclanker.alchemist.config;

import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JacksonException;

@Configuration
public class ChatToolConfig {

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

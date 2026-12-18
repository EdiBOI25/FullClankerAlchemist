package fullclanker.alchemist.config;

import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Hooks;

/** Turns on Reactor's automatic context propagation at startup. */
@Configuration
public class ReactorContextConfig {

	public ReactorContextConfig() {
		Hooks.enableAutomaticContextPropagation();
	}

}

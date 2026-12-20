package fullclanker.alchemist.config;

import fullclanker.alchemist.AlchemistApplication;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StartupChecksTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"spring.ai.vectorstore.qdrant.port=0 | QDRANT_PORT (spring.ai.vectorstore.qdrant.port) must be between 1 and 65535, got 0",
			"spring.ai.ollama.base-url=localhost:2506 | OLLAMA_URL (spring.ai.ollama.base-url) must look like http://localhost:2506, got 'localhost:2506'",
			"item-index.sync.interval=0s | item-index.sync.interval must be positive, got PT0S"})
	void badSettingStopsStartup(String setting, String message) {
		assertThatThrownBy(() -> new SpringApplicationBuilder(AlchemistApplication.class)
				.run("--server.port=0", "--" + setting)
				.close())
				.hasRootCauseMessage(message);
	}

}

package fullclanker.mcp.config;

import fullclanker.mcp.McpApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SERVER_ADDRESS as an environment variable, which also sets server.address directly. */
@ExtendWith(OutputCaptureExtension.class)
class ServerAddressTest {

	@ParameterizedTest
	@ValueSource(strings = {"", " "})
	void blankAddressStopsStartup(String address) {
		assertThatThrownBy(() -> start(address).close())
				.hasRootCauseInstanceOf(IllegalStateException.class)
				.hasRootCauseMessage("SERVER_ADDRESS (server.address) must look like 127.0.0.1, got '" + address + "'");
	}

	@Test
	void everyInterfaceCanBeChosenOnPurpose(CapturedOutput output) {
		try (ConfigurableApplicationContext context = start("0.0.0.0")) {
			assertThat(context.getBean(ServerProperties.class).getAddress().getHostAddress()).isEqualTo("0.0.0.0");
		}

		assertThat(output).contains("Started").doesNotContainIgnoringCase("generated security password");
	}

	private static ConfigurableApplicationContext start(String address) {
		Map<String, Object> variables = new HashMap<>(System.getenv());
		variables.put("SERVER_ADDRESS", address);
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
				new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
		return new SpringApplicationBuilder(McpApplication.class).environment(environment).run("--server.port=0");
	}

}

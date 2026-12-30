package fullclanker.mcp.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/** Reads the shipped application.properties without the test overrides or this machine's environment variables. */
class DefaultSettingsTest {

	@ParameterizedTest
	@CsvSource({
			"server.port, 2502",
			"server.address, 127.0.0.1",
			"management.tracing.sampling.probability, 1.0",
			"alchemist-service.url, http://localhost:2500",
			"alchemist-service.read-timeout, 150s",
			"alchemist-service.login-timeout, 10s",
			"spring.http.clients.connect-timeout, 2s"})
	void defaultsWithoutEnvironmentVariables(String setting, String value) throws IOException {
		assertThat(shippedSettings().getProperty(setting)).isEqualTo(value);
	}

	@Test
	void alchemistUrlComesFromTheEnvironment() throws IOException {
		MockEnvironment settings = shippedSettings().withProperty("ALCHEMIST_URL", "http://alchemist-service:2500");

		assertThat(settings.getProperty("alchemist-service.url")).isEqualTo("http://alchemist-service:2500");
	}

	private static MockEnvironment shippedSettings() throws IOException {
		MockEnvironment environment = new MockEnvironment();
		environment.getPropertySources().addLast(new ResourcePropertySource("classpath:application.properties"));
		return environment;
	}

}

package fullclanker.mcp.config;

import fullclanker.mcp.McpApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlchemistUrlTest {

	@ParameterizedTest
	@ValueSource(strings = {"http://localhost:2500", "http://alchemist-service:2500", "https://game.example.com",
			"HTTP://localhost:2500", "http://127.0.0.1:2500/", "http://[::1]:2500", "http://alchemist-service:2500/api"})
	void validUrlIsAccepted(String url) {
		assertThat(clientFor(url)).isNotNull();
	}

	@ParameterizedTest
	@ValueSource(strings = {"localhost:2500", "http://localhost:2500 ", "ftp://alchemist-service", "http://",
			"http:localhost:2500", "http://my_host:2500", "http://:2500", "http://user@:2500", "/items", ""})
	void invalidUrlIsRefused(String url) {
		assertThatThrownBy(() -> clientFor(url))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("ALCHEMIST_URL (alchemist-service.url) must look like http://localhost:2500, got '" + url + "'");
	}

	@Test
	void invalidUrlStopsStartup() {
		assertThatThrownBy(() -> new SpringApplicationBuilder(McpApplication.class)
				.run("--server.port=0", "--alchemist-service.url=localhost:2500")
				.close())
				.hasRootCauseMessage("ALCHEMIST_URL (alchemist-service.url) must look like http://localhost:2500, got 'localhost:2500'");
	}

	private static RestClient clientFor(String url) {
		return new AlchemistClientConfig().alchemistClient(RestClient.builder(), ClientHttpRequestFactoryBuilder.jdk(),
				HttpClientSettings.defaults(), url, Duration.ofSeconds(5));
	}

}

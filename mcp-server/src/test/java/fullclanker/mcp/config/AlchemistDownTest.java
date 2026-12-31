package fullclanker.mcp.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/** The test settings point to a port nobody listens on. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.http.clients.connect-timeout=500ms")
@ExtendWith(OutputCaptureExtension.class)
class AlchemistDownTest {

	@LocalServerPort
	private int port;

	@Test
	void loginIsUnavailableButHealthStaysUp(CapturedOutput output) {
		RestTestClient client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();

		client.get().uri("/actuator/metrics")
				.headers(headers -> headers.setBasicAuth("alice", "philosopher-stone"))
				.exchange()
				.expectStatus().isEqualTo(503)
				.expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.expectHeader().doesNotExist(HttpHeaders.WWW_AUTHENTICATE)
				.expectBody().jsonPath("$.detail").isEqualTo("The game is unavailable, try again later");
		client.get().uri("/actuator/health").exchange().expectStatus().isOk();

		assertThat(output)
				.contains("Could not check a login with alchemist-service: java.net.")
				.doesNotContain("philosopher-stone", HttpHeaders.encodeBasicAuth("alice", "philosopher-stone", null));
	}

}

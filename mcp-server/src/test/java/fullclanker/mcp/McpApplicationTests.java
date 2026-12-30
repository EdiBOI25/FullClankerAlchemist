package fullclanker.mcp;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.zipkin.autoconfigure.ZipkinProperties;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"ZIPKIN_ENDPOINT=http://zipkin:9411/api/v2/spans", "SERVER_ADDRESS=0.0.0.0"})
@AutoConfigureMockMvc
class McpApplicationTests {

	private static final FakeAlchemist alchemist = new FakeAlchemist();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private ZipkinProperties zipkin;

	@Autowired
	private ServerProperties server;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("alchemist-service.url", alchemist::url);
	}

	@BeforeAll
	static void registerAlice() {
		alchemist.player("alice", "philosopher-stone");
	}

	@AfterAll
	static void stopServer() {
		alchemist.close();
	}

	@Test
	void actuatorHealthIsUp() {
		assertThat(mvc.get().uri("/actuator/health"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$.status")
				.isEqualTo("UP");
	}

	@ParameterizedTest
	@ValueSource(strings = {"/actuator/info", "/actuator/metrics"})
	void infoAndMetricsAreExposed(String path) {
		assertThat(mvc.get().uri(path).headers(headers -> headers.setBasicAuth("alice", "philosopher-stone"))).hasStatusOk();
	}

	@Test
	void zipkinEndpointComesFromTheEnvironment() {
		assertThat(zipkin.getEndpoint()).isEqualTo("http://zipkin:9411/api/v2/spans");
	}

	@Test
	void serverAddressComesFromTheEnvironment() {
		assertThat(server.getAddress().getHostAddress()).isEqualTo("0.0.0.0");
	}

}

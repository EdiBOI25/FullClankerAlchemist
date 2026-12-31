package fullclanker.mcp.config;

import fullclanker.mcp.FakeAlchemist;
import fullclanker.mcp.tool.AlchemistTools;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

import java.util.List;
import java.util.Map;

/** What every tool can read about its caller, seen by a tool that only this test has. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CallerContextTest {

	private static final FakeAlchemist alchemist = new FakeAlchemist();

	@LocalServerPort
	private int port;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("alchemist-service.url", alchemist::url);
	}

	@AfterAll
	static void stopServer() {
		alchemist.close();
	}

	@Test
	void toolGetsTheStoredUsernameAndTheHeaderAsSent() {
		alchemist.player("alice", "philosopher-stone");
		String authorization = "Basic " + HttpHeaders.encodeBasicAuth("ALICE", "philosopher-stone", null);

		RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build()
				.post().uri("/mcp")
				.accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
				.contentType(MediaType.APPLICATION_JSON)
				.header(HttpHeaders.AUTHORIZATION, authorization)
				.body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"who_am_i\"}}")
				.exchange()
				.expectStatus().isOk()
				.expectBody().jsonPath("$.result.content[0].text").isEqualTo("alice, " + authorization);
	}

	@TestConfiguration
	static class WhoAmI {

		@Bean
		List<SyncToolSpecification> whoAmI() {
			return List.of(new SyncToolSpecification(Tool.builder("who_am_i", Map.of("type", "object")).build(),
					(context, request) -> CallToolResult.builder()
							.addTextContent(context.get(AlchemistTools.USERNAME) + ", " + context.get(AlchemistTools.AUTHORIZATION))
							.build()));
		}

	}

}

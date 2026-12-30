package fullclanker.mcp.tool;

import fullclanker.mcp.FakeAlchemist;
import fullclanker.mcp.FakeAlchemist.Answer;
import fullclanker.mcp.SpanRecorder;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.McpHttpClientTransportAuthorizationException;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.BodyContentSpec;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** list_items through the MCP library's own client, or raw HTTP, against a fake alchemist-service. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
@Import(SpanRecorder.class)
class ListItemsTest {

	private static final String PASSWORD = "philosopher-stone";
	private static final String WATER = """
			{"id":2,"name":"Water","emoji":"💧","iconUrl":null,"tags":["liquid","natural"],"discoveredBy":null}""";
	private static final String LAVA = """
			{"id":5,"name":"Lava","emoji":"🌋","iconUrl":null,"tags":["hot","liquid"],"discoveredBy":"bob"}""";
	private static final String STEAM = """
			{"id":6,"name":"Steam","emoji":"♨️","iconUrl":"https://api.iconify.design/noto/hot-springs.svg","tags":["gas","hot"],"discoveredBy":"alice"}""";

	private static final CallToolRequest LIST_ITEMS = CallToolRequest.builder("list_items").build();

	private static final FakeAlchemist alchemist = new FakeAlchemist();

	@LocalServerPort
	private int port;

	@Autowired
	private SpanRecorder spans;

	@Autowired
	private JsonMapper json;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("alchemist-service.url", alchemist::url);
	}

	@BeforeEach
	void aliceOwnsWaterAndSteam() {
		alchemist.reset();
		alchemist.player("alice", PASSWORD);
		alchemist.items("alice", items(WATER, STEAM));
		spans.clear();
	}

	@AfterAll
	static void stopServer() {
		alchemist.close();
	}

	@Test
	void toolIsListedOnceWithTheChatsNameInputsAndDescription() {
		try (McpSyncClient client = connected(alice())) {
			assertThat(client.listTools().tools()).singleElement().satisfies(tool -> {
				assertThat(tool.name()).isEqualTo("list_items");
				assertThat(tool.description()).isEqualTo("Lists items with their emoji, tags and who discovered them first. "
						+ "Scope \"mine\" lists the player's collection, \"all\" every item anyone has discovered. "
						+ "With tags, lists only the items that have every one of them.");
				assertThat(tool.annotations().readOnlyHint()).isTrue();
				assertThat(tool.annotations().destructiveHint()).isFalse();
				assertThat(tool.inputSchema())
						.containsEntry("properties", Map.of(
								"scope", Map.of("type", "string", "enum", List.of("mine", "all"),
										"description", "\"mine\" (default): the player's own; \"all\": everyone's"),
								"tags", Map.of("type", "array", "items", Map.of("type", "string"),
										"description", "Tag names in English, e.g. [\"hot\"]")))
						.containsEntry("required", List.of());
			});
		}
	}

	@Test
	void returnsWhatRestReturns() {
		assertItems(call(Map.of()), WATER, STEAM);
	}

	static Stream<Arguments> validArguments() {
		String longest = "a".repeat(30);
		return Stream.of(
				arguments(Map.of(), "?scope=mine"),
				arguments(Map.of("scope", "mine"), "?scope=mine"),
				arguments(Map.of("scope", "all"), "?scope=all"),
				arguments(Map.of("tags", List.of()), "?scope=mine"),
				arguments(Map.of("tags", List.of("hot")), "?scope=mine&tag=hot"),
				arguments(Map.of("scope", "all", "tags", List.of("hot", "liquid")), "?scope=all&tag=hot&tag=liquid"),
				arguments(Map.of("tags", List.of("hot, liquid", "natural")), "?scope=mine&tag=hot&tag=liquid&tag=natural"),
				arguments(Map.of("tags", List.of(" hot\t")), "?scope=mine&tag=hot"),
				arguments(Map.of("tags", List.of(longest)), "?scope=mine&tag=" + longest),
				arguments(Map.of("tags", List.of(" " + longest + " ")), "?scope=mine&tag=" + longest),
				arguments(Map.of("tags", List.of("hot&scope=all", "1+1", "50%", "#1", "{scope}", "%20")),
						"?scope=mine&tag=hot%26scope%3Dall&tag=1%2B1&tag=50%25&tag=%231&tag=%7Bscope%7D&tag=%2520"),
				arguments(Map.of("tags", List.of("très chaud", "🔥")), "?scope=mine&tag=tr%C3%A8s%20chaud&tag=%F0%9F%94%A5"));
	}

	@ParameterizedTest
	@MethodSource("validArguments")
	void argumentsBecomeTheRestQuery(Map<String, Object> arguments, String query) {
		CallToolResult result = call(arguments);

		assertItems(result, WATER, STEAM);
		assertThat(itemRequests()).containsExactly("/items" + query);
	}

	@ParameterizedTest
	@ValueSource(strings = {"MINE", "everyone", ""})
	void unknownScopeIsRefusedBeforeAnyRequest(String scope) {
		assertRefused(call(Map.of("scope", scope)), "/scope: does not have a value in the enumeration [\"mine\", \"all\"]");
	}

	static Stream<List<String>> invalidTags() {
		return Stream.of(List.of("a".repeat(31)), List.of(""), List.of(" "), List.of("hot", " "), List.of("hot,,liquid"),
				List.of("hot,"), List.of("hot," + "a".repeat(31)));
	}

	@ParameterizedTest
	@MethodSource("invalidTags")
	void blankOrTooLongTagIsRefusedBeforeAnyRequest(List<String> tags) {
		assertRefused(call(Map.of("tags", tags)), "Each tag must be 1 to 30 characters");
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"{\"name\":\"list_items\"}",
			"{\"name\":\"list_items\",\"arguments\":null}",
			"{\"name\":\"list_items\",\"arguments\":{\"scope\":null,\"tags\":null}}"})
	void missingArgumentsListThePlayersItems(String params) {
		callRaw(params)
				.jsonPath("$.result.isError").isEqualTo(false)
				.jsonPath("$.result.content.length()").isEqualTo(1)
				.jsonPath("$.result.content[0].text").value(String.class, text -> assertThat(json.readTree(text))
						.isEqualTo(json.readTree(items(WATER, STEAM))));

		assertThat(itemRequests()).containsExactly("/items?scope=mine");
	}

	@Test
	void wrongLoginCannotConnect() {
		assertThatThrownBy(() -> connected(basic("alice", "lead")))
				.cause().isInstanceOfSatisfying(McpHttpClientTransportAuthorizationException.class,
						refusal -> assertThat(refusal.getResponseInfo().statusCode()).isEqualTo(401));

		assertThat(alchemist.requests()).isNotEmpty().allMatch(request -> request.uri().equals("/auth/me"));
	}

	@ParameterizedTest
	@CsvSource({"alice, philosopher-stone", "zoë, gold🧪potion"})
	void loginReachesAlchemistServiceUnchanged(String username, String password) {
		alchemist.player(username, password);
		alchemist.items(username, items(WATER));

		assertItems(call(basic(username, password), Map.of()), WATER);

		assertThat(alchemist.headers("/items", HttpHeaders.AUTHORIZATION)).containsExactly(basic(username, password));
	}

	@Test
	void playersCallingAtTheSameTimeGetTheirOwnItems() throws Exception {
		alchemist.player("bob", "gold");
		alchemist.items("bob", items(LAVA));
		alchemist.answerTogether("/items", 2);
		int rounds = 5;

		try (McpSyncClient aliceClient = connected(alice()); McpSyncClient bobClient = connected(basic("bob", "gold"));
				ExecutorService players = Executors.newFixedThreadPool(2)) {
			for (int round = 0; round < rounds; round++) {
				Future<CallToolResult> alices = players.submit(() -> aliceClient.callTool(LIST_ITEMS));
				Future<CallToolResult> bobs = players.submit(() -> bobClient.callTool(LIST_ITEMS));
				assertItems(alices.get(), WATER, STEAM);
				assertItems(bobs.get(), LAVA);
			}
		}

		assertThat(itemRequests()).hasSize(2 * rounds);
	}

	@Test
	void callWithoutATraceStartsASampledOne() {
		callRaw("{\"name\":\"list_items\"}");

		assertThat(alchemist.headers("/items", "traceparent")).singleElement().asString()
				.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
	}

	@Test
	void callKeepsTheCallersTrace() {
		String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";

		callRaw("{\"name\":\"list_items\"}", "traceparent", "00-" + traceId + "-00f067aa0ba902b7-01");

		assertThat(alchemist.headers("/items", "traceparent")).singleElement().asString()
				.matches("00-" + traceId + "-[0-9a-f]{16}-01");
	}

	@Test
	void loginAndTagsStayOutOfTheLogAndSpans(CapturedOutput output) {
		callRaw("{\"name\":\"list_items\",\"arguments\":{\"scope\":\"all\",\"tags\":[\"volcanic\"]}}");
		callRaw("{\"name\":\"list_items\",\"arguments\":{\"tags\":[\"volcanic" + "c".repeat(30) + "\"]}}");

		assertThat(itemRequests()).containsExactly("/items?scope=all&tag=volcanic");
		awaitServerSpans(2);
		assertThat(spans.finished())
				.anyMatch(span -> span.contains("\"http.url\":\"" + alchemist.url() + "/items\""))
				.noneMatch(span -> span.contains("volcanic") || span.contains("scope=") || span.contains(encodedLogin()));
		assertThat(output).doesNotContain("volcanic", "scope=", encodedLogin(), PASSWORD);
	}

	static Stream<Answer> unexpectedAnswers() {
		return Stream.of(
				new Answer(404, "application/problem+json", "{\"status\":404,\"detail\":\"maintenance\"}"),
				new Answer(500, "text/html", "<h1>maintenance</h1>"),
				new Answer(302, "text/html", "<h1>maintenance</h1>"),
				new Answer(200, "text/html", "<h1>maintenance</h1>"),
				Answer.json("maintenance"));
	}

	@ParameterizedTest
	@MethodSource("unexpectedAnswers")
	void unexpectedAnswerIsAnErrorAndStaysOutOfTheLogAndSpans(Answer answer, CapturedOutput output) {
		alchemist.answer("/items", answer);

		callRaw("{\"name\":\"list_items\"}").jsonPath("$.result.isError").isEqualTo(true);

		assertThat(itemRequests()).hasSize(1);
		awaitServerSpans(1);
		assertThat(spans.finished())
				.anyMatch(span -> span.contains("\"http.url\":\"" + alchemist.url() + "/items\""))
				.noneMatch(span -> span.contains("maintenance"));
		assertThat(output).doesNotContain("maintenance");
	}

	private CallToolResult call(Map<String, Object> arguments) {
		return call(alice(), arguments);
	}

	private CallToolResult call(String authorization, Map<String, Object> arguments) {
		try (McpSyncClient client = connected(authorization)) {
			return client.callTool(CallToolRequest.builder("list_items").arguments(arguments).build());
		}
	}

	/** Sends one tools/call as alice, without connecting first, with more header name-value pairs. */
	private BodyContentSpec callRaw(String params, String... headers) {
		return RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build()
				.post().uri("/mcp")
				.accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
				.contentType(MediaType.APPLICATION_JSON)
				.header(HttpHeaders.AUTHORIZATION, alice())
				.headers(all -> {
					for (int i = 0; i < headers.length; i += 2) {
						all.set(headers[i], headers[i + 1]);
					}
				})
				.body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":" + params + "}")
				.exchange()
				.expectStatus().isOk()
				.expectBody();
	}

	/** A request's own span finishes only after its answer is sent. */
	private void awaitServerSpans(int count) {
		await().untilAsserted(() -> assertThat(spans.finished()).filteredOn(span -> span.contains("\"SERVER\"")).hasSize(count));
	}

	private void assertItems(CallToolResult result, String... items) {
		assertThat(result.isError()).isFalse();
		assertThat(json.readTree(text(result))).isEqualTo(json.readTree(items(items)));
	}

	private static void assertRefused(CallToolResult result, String reason) {
		assertThat(result.isError()).isTrue();
		assertThat(text(result)).contains(reason);
		assertThat(itemRequests()).isEmpty();
	}

	private static List<String> itemRequests() {
		return alchemist.requests().stream().map(FakeAlchemist.Request::uri).filter(uri -> uri.startsWith("/items")).toList();
	}

	private McpSyncClient connected(String authorization) {
		McpSyncClient client = McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
				.addHttpRequestCustomizer((request, method, uri, body, context) -> request.setHeader(HttpHeaders.AUTHORIZATION, authorization))
				.build()).build();
		client.initialize();
		return client;
	}

	private static String text(CallToolResult result) {
		assertThat(result.content()).singleElement().isInstanceOf(TextContent.class);
		return ((TextContent) result.content().getFirst()).text();
	}

	private static String items(String... items) {
		return "[" + String.join(",", items) + "]";
	}

	private static String alice() {
		return basic("alice", PASSWORD);
	}

	private static String encodedLogin() {
		return alice().substring("Basic ".length());
	}

	private static String basic(String username, String password) {
		return "Basic " + HttpHeaders.encodeBasicAuth(username, password, StandardCharsets.UTF_8);
	}

}

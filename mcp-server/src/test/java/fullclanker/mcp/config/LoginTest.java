package fullclanker.mcp.config;

import brave.handler.MutableSpan;
import brave.handler.SpanHandler;
import brave.propagation.TraceContext;
import fullclanker.mcp.FakeAlchemist;
import fullclanker.mcp.FakeAlchemist.Answer;
import fullclanker.mcp.FakeAlchemist.Request;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** The login over real HTTP on both sides, against a fake alchemist-service. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "alchemist-service.login-timeout=500ms")
@ExtendWith(OutputCaptureExtension.class)
class LoginTest {

	private static final String PASSWORD = "philosopher-stone";
	private static final String PROTECTED = "/actuator/metrics";
	private static final String MCP_ACCEPT = "application/json, text/event-stream";

	private static final FakeAlchemist alchemist = new FakeAlchemist();
	private static final List<String> finishedSpans = new CopyOnWriteArrayList<>();

	@LocalServerPort
	private int port;

	@Autowired
	private AlchemistLogin login;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("alchemist-service.url", alchemist::url);
	}

	@BeforeEach
	void onlyAliceIsRegistered() {
		alchemist.reset();
		alchemist.player("alice", PASSWORD);
		finishedSpans.clear();
	}

	@AfterAll
	static void stopServer() {
		alchemist.close();
	}

	@ParameterizedTest
	@ValueSource(strings = {PASSWORD, "café-au-lait", "gold🧪potion", "with:colon"})
	void validLoginReachesAlchemistServiceUnchanged(String password) {
		alchemist.player("alice", password);

		get(PROTECTED, basic("alice", password)).expectStatus().isOk();

		assertThat(alchemist.requests()).containsExactly(new Request("/auth/me", "alice:" + password));
	}

	@Test
	void usernameIsTheStoredSpelling() {
		var authentication = login.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("ALICE", PASSWORD));

		assertThat(authentication.getName()).isEqualTo("alice");
		assertThat(authentication.getCredentials()).isNull();
	}

	static Stream<Arguments> refusedLogins() {
		return Stream.of(
				arguments("wrong password", basic("alice", "lead"), 1),
				arguments("unknown player", basic("bob", PASSWORD), 1),
				arguments("no header", null, 0),
				arguments("bearer token", "Bearer alice", 0),
				arguments("basic without credentials", "Basic", 0),
				arguments("not base64", "Basic alice:" + PASSWORD, 0),
				arguments("no colon", "Basic YWxpY2U=", 0));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedLogins")
	void wrongMissingOrNonBasicLoginIsRefused(String name, String authorization, int checks) {
		assertUnauthorized(get(PROTECTED, authorization));

		assertThat(alchemist.requests()).hasSize(checks);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {MCP_ACCEPT, "text/event-stream", "text/html"})
	void errorsAreProblemDetailWhateverTheClientAccepts(String accept) {
		assertUnauthorized(get(PROTECTED, null, HttpHeaders.ACCEPT, accept));
		assertProblem(get(PROTECTED, alice(), HttpHeaders.ACCEPT, accept, HttpHeaders.ORIGIN, "http://evil.example"),
				403, "Access denied");
		alchemist.answer("/auth/me", new Answer(500, null, ""));
		assertUnavailable(get(PROTECTED, alice(), HttpHeaders.ACCEPT, accept));
	}

	static Stream<Arguments> unexpectedAnswers() {
		String user = "{\"username\":\"alice\",\"role\":\"USER\"}";
		return Stream.of(
				arguments("status 201", new Answer(201, "application/json", user)),
				arguments("status 204", new Answer(204, null, "")),
				arguments("status 302", new Answer(302, "application/json", user)),
				arguments("status 403", new Answer(403, "application/json", user)),
				arguments("status 404", new Answer(404, "application/json", user)),
				arguments("status 429", new Answer(429, "application/json", user)),
				arguments("status 500", new Answer(500, "application/json", user)),
				arguments("status 503", new Answer(503, "text/html", "<h1>Proxy error</h1>")),
				arguments("unreadable body", new Answer(200, "text/html", "<h1>alice</h1>")),
				arguments("unreadable body", Answer.json("maintenance")),
				arguments("unreadable body", new Answer(200, "application/json", "[" + user + "]")),
				arguments("unreadable body", new Answer(200, "nonsense", user)),
				arguments("no username", new Answer(200, "application/json", "")),
				arguments("no username", Answer.json("null")),
				arguments("no username", Answer.json("{}")),
				arguments("no username", Answer.json("{\"username\":null,\"role\":\"USER\"}")),
				arguments("no username", Answer.json("{\"username\":\" \",\"role\":\"USER\"}")));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("unexpectedAnswers")
	void unexpectedAnswerMeansUnavailable(String reason, Answer answer, CapturedOutput output) {
		alchemist.answer("/auth/me", answer);

		assertUnavailable(get(PROTECTED, alice()));

		assertThat(alchemist.requests()).hasSize(1);
		assertThat(output).contains("WARN").contains("Could not check a login with alchemist-service: " + reason);
		assertNoSecrets(output);
		assertThat(finishedSpans).isNotEmpty();
		if (!answer.body().isEmpty()) {
			assertThat(output).doesNotContain(answer.body());
			assertThat(finishedSpans).noneMatch(span -> span.contains("<h1>") || span.contains("USER") || span.contains("maintenance"));
		}
	}

	@Test
	void tooSlowAnswerMeansUnavailableAndIsNotRetried(CapturedOutput output) {
		alchemist.hang("/auth/me");

		assertUnavailable(get(PROTECTED, alice()));

		assertThat(alchemist.requests()).hasSize(1);
		assertThat(output).contains("Could not check a login with alchemist-service: java.net.http.HttpTimeoutException");
		assertNoSecrets(output);
	}

	@Test
	void droppedConnectionMeansUnavailable(CapturedOutput output) {
		alchemist.hangUp("/auth/me");

		assertUnavailable(get(PROTECTED, alice()));

		assertThat(output).contains("Could not check a login with alchemist-service: java.io.IOException");
		assertNoSecrets(output);
	}

	@ParameterizedTest
	@CsvSource({
			"/actuator/health, http://localhost:2502",
			"/actuator/metrics, http://localhost:2502",
			"/unknown, http://localhost:2502",
			"/actuator/health, null",
			"/actuator/health, ''"})
	void anyOriginIsRefusedOnEveryPath(String path, String origin) {
		assertProblem(get(path, alice(), HttpHeaders.ORIGIN, origin), 403, "Access denied");
		assertUnauthorized(get(path, null, HttpHeaders.ORIGIN, origin));
		assertUnauthorized(get(path, basic("alice", "lead"), HttpHeaders.ORIGIN, origin));
	}

	@Test
	void healthIsOpen() {
		get("/actuator/health", null).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("UP");

		assertThat(alchemist.requests()).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {"/actuator/info", "/actuator/metrics"})
	void otherActuatorEndpointsNeedALogin(String path) {
		assertUnauthorized(get(path, null));
		get(path, alice()).expectStatus().isOk();
	}

	@Test
	void unknownPathIsNotFoundOnlyWithALogin() {
		assertUnauthorized(get("/unknown", null, HttpHeaders.ACCEPT, MCP_ACCEPT));
		get("/unknown", alice(), HttpHeaders.ACCEPT, MCP_ACCEPT)
				.expectStatus().isNotFound()
				.expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody().jsonPath("$.status").isEqualTo(404);
	}

	@ParameterizedTest
	@CsvSource({"GET, /logout", "POST, /logout", "GET, /error", "POST, /unknown"})
	void nothingElseIsOpen(String method, String path) {
		assertUnauthorized(client().method(HttpMethod.valueOf(method)).uri(path).exchange());
	}

	/** Spring rejects the ";" before the security rules run and sends the request on to the error page. */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "http://localhost:2502")
	void internalErrorPageAnswersWithoutALogin(String origin) {
		get("/actuator/metrics;v=1", null, HttpHeaders.ORIGIN, origin)
				.expectStatus().isBadRequest()
				.expectBody().jsonPath("$.status").isEqualTo(400);
	}

	@Test
	void everyRequestIsCheckedAgain() {
		get(PROTECTED, alice()).expectStatus().isOk();
		get(PROTECTED, alice()).expectStatus().isOk();
		assertThat(alchemist.requests()).hasSize(2);

		alchemist.player("alice", "new-password");

		assertUnauthorized(get(PROTECTED, alice()));
		get(PROTECTED, basic("alice", "new-password")).expectStatus().isOk();
	}

	@Test
	void loginStaysOutOfTheLogAndSpans(CapturedOutput output) {
		get(PROTECTED, alice()).expectStatus().isOk();
		assertUnauthorized(get(PROTECTED, "Basic alice:" + PASSWORD));

		assertNoSecrets(output);
	}

	private static void assertNoSecrets(CapturedOutput output) {
		assertThat(output).doesNotContain(PASSWORD, alice().substring("Basic ".length()));
		assertThat(finishedSpans).noneMatch(span -> span.contains(PASSWORD) || span.contains(alice().substring("Basic ".length())));
	}

	private static void assertUnauthorized(ResponseSpec response) {
		response.expectHeader().valueMatches(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=.*");
		assertProblem(response, 401, "Invalid or missing credentials");
	}

	private static void assertUnavailable(ResponseSpec response) {
		response.expectHeader().doesNotExist(HttpHeaders.WWW_AUTHENTICATE);
		assertProblem(response, 503, "The game is unavailable, try again later");
	}

	private static void assertProblem(ResponseSpec response, int status, String detail) {
		response.expectStatus().isEqualTo(status)
				.expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.expectHeader().doesNotExist(HttpHeaders.SET_COOKIE)
				.expectBody()
				.jsonPath("$.status").isEqualTo(status)
				.jsonPath("$.detail").isEqualTo(detail);
	}

	/** GET with the Authorization header and more header name-value pairs; a null value leaves the header out. */
	private ResponseSpec get(String path, String authorization, String... headers) {
		return client().get().uri(path).headers(all -> {
			if (authorization != null) {
				all.set(HttpHeaders.AUTHORIZATION, authorization);
			}
			for (int i = 0; i < headers.length; i += 2) {
				if (headers[i + 1] != null) {
					all.set(headers[i], headers[i + 1]);
				}
			}
		}).exchange().expectHeader().doesNotExist(HttpHeaders.SET_COOKIE);
	}

	private RestTestClient client() {
		return RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
	}

	private static String alice() {
		return basic("alice", PASSWORD);
	}

	private static String basic(String username, String password) {
		return "Basic " + HttpHeaders.encodeBasicAuth(username, password, StandardCharsets.UTF_8);
	}

	@TestConfiguration
	static class SpanRecorder {

		/** Keeps each finished span as JSON, with every tag and the error. */
		@Bean
		SpanHandler spanRecorder() {
			return new SpanHandler() {
				@Override
				public boolean end(TraceContext context, MutableSpan span, Cause cause) {
					finishedSpans.add(span.toString());
					return true;
				}
			};
		}

	}

}

package fullclanker.mcp.tool;

import fullclanker.mcp.exception.InvalidToolInputException;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.util.JsonHelper;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient.RequestHeadersSpec;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** Runs every tool: sends its request as the caller, turns any failure into an error the client may read, and logs one line. */
final class ToolCall {

	private static final Logger log = LoggerFactory.getLogger(ToolCall.class);

	/** The statuses whose detail is written for the player. */
	private static final Set<Integer> EXPECTED_FAILURES = Set.of(400, 401, 404, 429, 502, 503);

	private static final ParameterizedTypeReference<JsonNode> PROBLEM = new ParameterizedTypeReference<>() {
	};

	private static final JsonHelper json = new JsonHelper();

	private ToolCall() {
	}

	/** The request supplier checks the tool's input first and throws {@link InvalidToolInputException} if it's bad. */
	static CallToolResult run(String tool, McpTransportContext context, ParameterizedTypeReference<?> replyType,
			Supplier<RequestHeadersSpec<?>> request) {
		long start = System.nanoTime();
		CallToolResult result = result(tool, context, replyType, request);
		log.info("Tool call {} from {} (outcome={}, duration={} ms)", tool, context.get(AlchemistTools.USERNAME),
				result.isError() ? "failed" : "ok", (System.nanoTime() - start) / 1_000_000);
		return result;
	}

	private static CallToolResult result(String tool, McpTransportContext context, ParameterizedTypeReference<?> replyType,
			Supplier<RequestHeadersSpec<?>> request) {
		try {
			return request.get()
					.header(HttpHeaders.AUTHORIZATION, (String) context.get(AlchemistTools.AUTHORIZATION))
					.exchange((sent, response) -> reply(response, replyType));
		} catch (InvalidToolInputException e) {
			return error(e.getMessage());
		} catch (RuntimeException e) {
			IOException connectionFailure = connectionFailure(e);
			if (connectionFailure != null) {
				log.warn("Tool call {} could not reach alchemist-service: {}", tool, connectionFailure.toString());
				return error("The game is unavailable, try again later");
			}
			log.error("Tool call {} failed", tool, e);
			return error("Something went wrong, try again later");
		}
	}

	/** The exceptions thrown here end up in the span and the log, so none may quote the answer's body. */
	private static CallToolResult reply(ConvertibleClientHttpResponse response, ParameterizedTypeReference<?> replyType)
			throws IOException {
		int status = response.getStatusCode().value();
		if (status == 200) {
			return CallToolResult.builder().addTextContent(json.toJson(body(response, replyType))).build();
		}
		if (!EXPECTED_FAILURES.contains(status)) {
			throw new IllegalStateException("alchemist-service answered " + status);
		}
		JsonNode detail = body(response, PROBLEM).path("detail");
		if (!detail.isString() || detail.stringValue().isBlank()) {
			throw new IllegalStateException("alchemist-service answered " + status + " without a detail");
		}
		return error(detail.stringValue());
	}

	private static <T> T body(ConvertibleClientHttpResponse response, ParameterizedTypeReference<T> type) throws IOException {
		String problem = "alchemist-service answered " + response.getStatusCode().value() + " with an unreadable body, ";
		T body;
		try {
			body = response.bodyTo(type);
		} catch (RuntimeException e) {
			IOException connectionFailure = connectionFailure(e);
			if (connectionFailure != null) {
				throw connectionFailure;
			}
			throw new IllegalStateException(problem + NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
		}
		if (body == null) {
			throw new IllegalStateException(problem + "empty");
		}
		return body;
	}

	/** The IOException behind a timeout or a lost connection, or null if the failure is something else. */
	private static IOException connectionFailure(Throwable failure) {
		return Stream.iterate(failure, Objects::nonNull, Throwable::getCause)
				.filter(IOException.class::isInstance)
				.map(IOException.class::cast)
				.findFirst()
				.orElse(null);
	}

	private static CallToolResult error(String message) {
		return CallToolResult.builder().isError(true).addTextContent(message).build();
	}

}

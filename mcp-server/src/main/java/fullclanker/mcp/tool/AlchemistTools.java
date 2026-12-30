package fullclanker.mcp.tool;

import fullclanker.mcp.dto.ItemDto;
import fullclanker.mcp.dto.Scope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** The game's tools for AI clients. They call alchemist-service with the caller's own login, so they act as that player. */
@Component
public class AlchemistTools {

	/** Transport context key of the caller's Authorization header. */
	public static final String AUTHORIZATION = "authorization";

	/** Transport context key of the caller's username, as stored. */
	public static final String USERNAME = "username";

	private static final int MAX_TAG_LENGTH = 30;

	private static final String SCOPE_DESCRIPTION = "\"mine\" (default): the player's own; \"all\": everyone's";

	private final RestClient client;

	public AlchemistTools(@Qualifier("alchemistClient") RestClient client) {
		this.client = client;
	}

	@McpTool(name = "list_items", description = """
			Lists items with their emoji, tags and who discovered them first. \
			Scope "mine" lists the player's collection, "all" every item anyone has discovered. \
			With tags, lists only the items that have every one of them.""",
			annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, openWorldHint = false))
	public List<ItemDto> listItems(
			@McpToolParam(required = false, description = SCOPE_DESCRIPTION) Scope scope,
			@McpToolParam(required = false, description = "Tag names in English, e.g. [\"hot\"]") List<String> tags,
			McpTransportContext context) {
		List<String> tagNames = tags == null ? List.of() : normalizedTags(tags);
		List<String> values = new ArrayList<>();
		values.add((scope == null ? Scope.mine : scope).name());
		values.addAll(tagNames);
		return client.get()
				.uri("/items?scope={scope}" + "&tag={tag}".repeat(tagNames.size()), values.toArray())
				.header(HttpHeaders.AUTHORIZATION, (String) context.get(AUTHORIZATION))
				.retrieve()
				// The default error quotes the answer's body, which would end up in the span.
				.onStatus(status -> !status.isSameCodeAs(HttpStatus.OK), (request, response) -> {
					throw new IllegalStateException("alchemist-service answered " + response.getStatusCode().value());
				})
				.body(new ParameterizedTypeReference<>() {
				});
	}

	/** Splits at commas and strips each tag, then requires 1 to 30 characters, like GET /items. */
	private static List<String> normalizedTags(List<String> tags) {
		List<String> normalized = tags.stream()
				.flatMap(tag -> Stream.of(tag.split(",", -1)))
				.map(String::strip)
				.toList();
		if (normalized.stream().anyMatch(tag -> tag.isEmpty() || tag.length() > MAX_TAG_LENGTH)) {
			throw new IllegalArgumentException("Each tag must be 1 to " + MAX_TAG_LENGTH + " characters");
		}
		return normalized;
	}

}

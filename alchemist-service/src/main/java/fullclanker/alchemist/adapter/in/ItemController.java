package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemSearchResult;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.port.in.FindItems;
import fullclanker.alchemist.domain.port.in.SearchItems;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Validated
public class ItemController {

	private static final String INVALID_TAG = "Tag fields must be valid";
	private static final String INVALID_SCOPE = "Scope must be mine or all";
	private static final String INVALID_QUERY = "Query must be 1 to 100 characters";
	private static final String REPEATED_QUERY = "Query must be given once";

	private final FindItems findItems;

	private final SearchItems searchItems;

	public ItemController(FindItems findItems, SearchItems searchItems) {
		this.findItems = findItems;
		this.searchItems = searchItems;
	}

	@GetMapping("/items")
	public List<ItemDto> findAll(
			@AuthenticationPrincipal UserDetails user,
			@RequestParam(name = "scope", required = false) String scope,
			@RequestParam(name = "tag", required = false)
			@Size(min = 1)
			List<@NotBlank @Size(max = 30) String> tags,
			HttpServletRequest request) {
		rejectArrayParameter(request, "tag", INVALID_TAG);
		rejectArrayParameter(request, "scope", INVALID_SCOPE);
		Scope parsedScope = Scope.from(scope);
		if (tags == null) {
			return findItems.findAll(user.getUsername(), parsedScope);
		}
		validateRawTags(request.getParameterValues("tag"));
		List<String> normalizedTags = tags.stream()
				.map(String::trim)
				.toList();
		return findItems.findByTags(user.getUsername(), parsedScope, normalizedTags);
	}

	/** Up to 5 items closest in meaning to {@code q}, best first, each with its score. */
	@GetMapping("/items/search")
	public List<ItemSearchResult> search(
			@AuthenticationPrincipal UserDetails user,
			@RequestParam(name = "scope", required = false) String scope,
			HttpServletRequest request) {
		rejectArrayParameter(request, "q", REPEATED_QUERY);
		rejectArrayParameter(request, "scope", INVALID_SCOPE);
		String[] rawQueries = request.getParameterValues("q");
		if (rawQueries == null) {
			throw new IllegalArgumentException(INVALID_QUERY);
		}
		if (rawQueries.length > 1) {
			throw new IllegalArgumentException(REPEATED_QUERY);
		}
		String query = rawQueries[0].strip();
		int length = query.codePointCount(0, query.length());
		if (length < 1 || length > 100) {
			throw new IllegalArgumentException(INVALID_QUERY);
		}
		return searchItems.search(user.getUsername(), Scope.from(scope), query);
	}

	private static void rejectArrayParameter(HttpServletRequest request, String name, String message) {
		if (request.getParameterValues(name + "[]") != null) {
			throw new IllegalArgumentException(message);
		}
	}

	private static void validateRawTags(String[] rawTags) {
		List<String> values = rawTags.length == 1
				? List.of(rawTags[0].split(",", -1))
				: List.of(rawTags);
		if (values.stream().anyMatch(tag -> tag.isBlank() || tag.length() > 30)) {
			throw new IllegalArgumentException(INVALID_TAG);
		}
	}

}

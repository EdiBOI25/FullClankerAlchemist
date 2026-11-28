package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.port.in.FindItems;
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

	private final FindItems findItems;

	public ItemController(FindItems findItems) {
		this.findItems = findItems;
	}

	@GetMapping("/items")
	public List<ItemDto> findAll(
			@AuthenticationPrincipal UserDetails user,
			@RequestParam(name = "scope", required = false) String scope,
			@RequestParam(name = "tag", required = false)
			@Size(min = 1)
			List<@NotBlank @Size(max = 30) String> tags,
			HttpServletRequest request) {
		rejectArrayParameter(request);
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

	private static void rejectArrayParameter(HttpServletRequest request) {
		if (request.getParameterValues("tag[]") != null) {
			throw new IllegalArgumentException("Tag fields must be valid");
		}
		if (request.getParameterValues("scope[]") != null) {
			throw new IllegalArgumentException("Scope must be mine or all");
		}
	}

	private static void validateRawTags(String[] rawTags) {
		List<String> values = rawTags.length == 1
				? List.of(rawTags[0].split(",", -1))
				: List.of(rawTags);
		if (values.stream().anyMatch(tag -> tag.isBlank() || tag.length() > 30)) {
			throw new IllegalArgumentException("Tag fields must be valid");
		}
	}

}

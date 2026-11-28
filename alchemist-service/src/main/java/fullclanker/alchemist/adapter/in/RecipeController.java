package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.port.in.FindRecipes;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class RecipeController {

	private static final int MAX_ITEM_NAME_LENGTH = 50;

	private final FindRecipes findRecipes;

	public RecipeController(FindRecipes findRecipes) {
		this.findRecipes = findRecipes;
	}

	@GetMapping("/recipes")
	public List<RecipeDto> findAll(
			@AuthenticationPrincipal UserDetails user,
			@RequestParam(name = "scope", required = false) String scope,
			@RequestParam(name = "item", required = false) String item,
			HttpServletRequest request) {
		rejectList(request, "item");
		if (request.getParameterValues("scope[]") != null) {
			throw new IllegalArgumentException("Scope must be mine or all");
		}
		Scope parsedScope = Scope.from(scope);
		if (item == null) {
			return findRecipes.findAll(user.getUsername(), parsedScope);
		}
		return findRecipes.findByItem(user.getUsername(), parsedScope, normalizedItem(item));
	}

	/** Rejects "name=a&amp;name=b" and "name[]=a": the parameter takes a single value. */
	private static void rejectList(HttpServletRequest request, String name) {
		String[] values = request.getParameterValues(name);
		if (request.getParameterValues(name + "[]") != null || (values != null && values.length > 1)) {
			throw new IllegalArgumentException(name + " takes a single value");
		}
	}

	/** Strips surrounding whitespace, then requires 1 to 50 characters, so blankness and length use the same value. */
	private static String normalizedItem(String item) {
		String name = item.strip();
		if (name.isEmpty() || name.length() > MAX_ITEM_NAME_LENGTH) {
			throw new IllegalArgumentException("Item must be 1 to " + MAX_ITEM_NAME_LENGTH + " characters");
		}
		return name;
	}

}

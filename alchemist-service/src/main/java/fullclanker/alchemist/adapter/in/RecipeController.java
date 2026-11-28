package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.port.in.FindRecipes;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Validated
public class RecipeController {

	private final FindRecipes findRecipes;

	public RecipeController(FindRecipes findRecipes) {
		this.findRecipes = findRecipes;
	}

	@GetMapping("/recipes")
	public List<RecipeDto> findAll(
			@AuthenticationPrincipal UserDetails user,
			@RequestParam(name = "scope", required = false) String scope,
			@RequestParam(name = "item", required = false)
			@Size(max = 50)
			@Pattern(regexp = ".*\\S.*", message = "must not be blank")
			String item) {
		Scope parsedScope = scope == null ? Scope.MINE : Scope.from(scope);
		if (item == null) {
			return findRecipes.findAll(user.getUsername(), parsedScope);
		}
		return findRecipes.findByItem(user.getUsername(), parsedScope, item.trim());
	}

}

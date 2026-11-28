package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.port.in.FindRecipes;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class RecipeController {

	private final FindRecipes findRecipes;

	public RecipeController(FindRecipes findRecipes) {
		this.findRecipes = findRecipes;
	}

	@GetMapping("/recipes")
	public List<RecipeDto> findAll(
			@AuthenticationPrincipal UserDetails user,
			@RequestParam(name = "scope", required = false) String scope) {
		Scope parsedScope = scope == null ? Scope.MINE : Scope.from(scope);
		return findRecipes.findAll(user.getUsername(), parsedScope);
	}

}

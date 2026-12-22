package fullclanker.ai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record GenerateRequest(
		@NotBlank @Size(max = 50) String a,
		@NotBlank @Size(max = 50) String b,
		@Size(max = 5) List<@NotBlank @Size(max = 50) String> similar) {

	public GenerateRequest {
		similar = similar == null ? List.of() : similar;
	}
}

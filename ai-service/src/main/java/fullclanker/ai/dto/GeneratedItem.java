package fullclanker.ai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record GeneratedItem(
		@NotBlank @Size(max = 50) @Pattern(regexp = PRINTABLE_ASCII) String name,
		@NotBlank @Size(max = 16) String emoji,
		@NotEmpty @Size(max = 5) List<@NotBlank @Size(max = 30) @Pattern(regexp = PRINTABLE_ASCII) String> tags) {

	public static final String PRINTABLE_ASCII = "[\\x20-\\x7E]*";
}

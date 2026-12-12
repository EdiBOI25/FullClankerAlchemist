package fullclanker.alchemist.domain.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatRequestTest {

	private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	private List<String> invalidFields(String message) {
		return validator.validate(new ChatRequest(message, null)).stream()
				.map(ConstraintViolation::getPropertyPath)
				.map(Object::toString)
				.toList();
	}

	@Test
	void messageOf300CharactersPasses() {
		assertThat(invalidFields("a".repeat(300))).isEmpty();
	}

	@Test
	void messageOf301CharactersIsRejected() {
		assertThat(validator.validate(new ChatRequest("a".repeat(301), null)).stream()
				.map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
				.toList())
				.containsExactly("message: must be at most 300 characters");
	}

	@Test
	void threeHundredEmojiCountAs300CharactersAndPass() {
		assertThat(invalidFields("🔥".repeat(300))).isEmpty();
	}

	@Test
	void threeHundredAndOneEmojiAreRejected() {
		assertThat(invalidFields("🔥".repeat(301))).containsExactly("message");
	}

	@Test
	void surroundingSpacesAreStrippedBeforeTheLengthCheck() {
		assertThat(new ChatRequest("  " + "a".repeat(300) + "  ", null).message()).isEqualTo("a".repeat(300));
		assertThat(invalidFields("  " + "a".repeat(300) + "  ")).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "   ", "\t\n"})
	void blankMessageIsRejected(String message) {
		assertThat(invalidFields(message)).containsExactly("message");
	}

	@Test
	void missingMessageIsRejected() {
		assertThat(invalidFields(null)).containsExactly("message");
	}

	@Test
	void toStringHidesTheMessage() {
		assertThat(new ChatRequest("my secret plan", "wizard").toString())
				.contains("wizard")
				.doesNotContain("my secret plan");
	}

}

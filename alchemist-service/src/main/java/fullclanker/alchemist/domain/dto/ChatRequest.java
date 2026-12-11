package fullclanker.alchemist.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatRequest(@NotBlank @Size(max = 300) String message, String tone) {

	/** Strips the message, so the length check and the model see the same text. */
	public ChatRequest {
		message = message == null ? null : message.strip();
	}

	/** Leaves the message out, so logs and exception messages never show it. */
	@Override
	public String toString() {
		return "ChatRequest[tone=" + tone + "]";
	}

}

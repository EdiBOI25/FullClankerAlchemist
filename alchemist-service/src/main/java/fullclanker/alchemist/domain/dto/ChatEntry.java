package fullclanker.alchemist.domain.dto;

import fullclanker.alchemist.domain.model.ChatRole;

/** One stored chat message: who wrote it and its text. */
public record ChatEntry(ChatRole role, String content) {
}

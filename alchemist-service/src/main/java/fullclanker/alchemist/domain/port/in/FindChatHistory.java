package fullclanker.alchemist.domain.port.in;

import fullclanker.alchemist.domain.dto.ChatEntry;

import java.util.List;

public interface FindChatHistory {

	/** The user's stored chat messages, oldest first. */
	List<ChatEntry> historyOf(String username);

}

package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.model.ChatMessage;
import fullclanker.alchemist.domain.model.ChatRole;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.ForgetChat;
import fullclanker.alchemist.domain.port.in.RememberChat;
import fullclanker.alchemist.domain.port.out.ChatMessageRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/** Each user's chat messages in chat_message, the last 20 kept. */
@Service
public class ChatHistoryService implements FindChatHistory, RememberChat, ForgetChat {

	/** How many stored messages each user's chat keeps. */
	private static final int MAX_MESSAGES = 20;

	private final ChatMessageRepository messages;

	private final UserRepository users;

	private final TransactionTemplate transactions;

	public ChatHistoryService(ChatMessageRepository messages, UserRepository users, TransactionTemplate transactions) {
		this.messages = messages;
		this.users = users;
		this.transactions = transactions;
	}

	@Override
	public List<ChatEntry> historyOf(String username) {
		return messages.findByUser_IdOrderByIdAsc(user(username).getId()).stream()
				.map(message -> new ChatEntry(message.getRole(), message.getContent()))
				.toList();
	}

	@Override
	public void remember(String username, String message, String reply) {
		User user = user(username);
		transactions.executeWithoutResult(status -> {
			List<ChatMessage> stored = messages.findByUser_IdOrderByIdAsc(user.getId());
			int over = stored.size() + 2 - MAX_MESSAGES;
			if (over > 0) {
				messages.deleteAll(stored.subList(0, over));
			}
			messages.saveAll(List.of(
					new ChatMessage(user, ChatRole.USER, stripAndCut(message)),
					new ChatMessage(user, ChatRole.ASSISTANT, stripAndCut(reply))));
		});
	}

	@Override
	public void forget(String username) {
		Long userId = user(username).getId();
		transactions.executeWithoutResult(status -> messages.deleteAllByUserId(userId));
	}

	private User user(String username) {
		return users.findByUsernameIgnoreCase(username)
				.orElseThrow(() -> new IllegalStateException("No user named " + username));
	}

	/** The text stripped, then cut to {@link ChatMessage#MAX_CONTENT} code points. */
	private static String stripAndCut(String text) {
		String stripped = text.strip();
		if (stripped.codePointCount(0, stripped.length()) <= ChatMessage.MAX_CONTENT) {
			return stripped;
		}
		return stripped.substring(0, stripped.offsetByCodePoints(0, ChatMessage.MAX_CONTENT));
	}

}

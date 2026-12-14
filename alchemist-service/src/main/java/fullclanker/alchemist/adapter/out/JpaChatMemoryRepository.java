package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.domain.model.ChatMessage;
import fullclanker.alchemist.domain.model.ChatRole;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.out.ChatMessageRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Spring AI chat memory stored in chat_message; the conversation id is the user's id. */
@Component
public class JpaChatMemoryRepository implements ChatMemoryRepository {

	private final ChatMessageRepository messages;

	private final UserRepository users;

	public JpaChatMemoryRepository(ChatMessageRepository messages, UserRepository users) {
		this.messages = messages;
		this.users = users;
	}

	@Override
	public List<String> findConversationIds() {
		return messages.findUserIds().stream().map(String::valueOf).toList();
	}

	@Override
	public List<Message> findByConversationId(String conversationId) {
		return messages.findByUser_IdOrderByIdAsc(Long.valueOf(conversationId)).stream()
				.map(JpaChatMemoryRepository::toMessage)
				.toList();
	}

	@Override
	@Transactional
	public void saveAll(String conversationId, List<Message> conversation) {
		Long userId = Long.valueOf(conversationId);
		messages.deleteAllByUserId(userId);
		User user = users.getReferenceById(userId);
		messages.saveAll(conversation.stream()
				.filter(JpaChatMemoryRepository::isStored)
				.map(message -> new ChatMessage(user, message instanceof UserMessage ? ChatRole.USER : ChatRole.ASSISTANT,
						stripAndCut(message.getText())))
				.toList());
	}

	/** Whether the message is a user message or a final reply, not a tool step. */
	private static boolean isStored(Message message) {
		return message instanceof UserMessage
				|| message instanceof AssistantMessage assistant && !assistant.hasToolCalls();
	}

	/** The text stripped, then cut to {@link ChatMessage#MAX_CONTENT} code points. */
	private static String stripAndCut(String text) {
		String stripped = text.strip();
		if (stripped.codePointCount(0, stripped.length()) <= ChatMessage.MAX_CONTENT) {
			return stripped;
		}
		return stripped.substring(0, stripped.offsetByCodePoints(0, ChatMessage.MAX_CONTENT));
	}

	@Override
	@Transactional
	public void deleteByConversationId(String conversationId) {
		messages.deleteAllByUserId(Long.valueOf(conversationId));
	}

	private static Message toMessage(ChatMessage message) {
		return switch (message.getRole()) {
			case USER -> new UserMessage(message.getContent());
			case ASSISTANT -> new AssistantMessage(message.getContent());
		};
	}

}

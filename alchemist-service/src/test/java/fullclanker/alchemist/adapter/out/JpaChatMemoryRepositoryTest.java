package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DataJpaTest
@Import(JpaChatMemoryRepository.class)
class JpaChatMemoryRepositoryTest {

	private static final String HASH = "h".repeat(60);

	@Autowired
	private JpaChatMemoryRepository memory;

	@Autowired
	private UserRepository users;

	private String alice;

	@BeforeEach
	void createUser() {
		alice = conversationOf(users.saveAndFlush(new User("alice", HASH, Role.USER)));
	}

	@Test
	void savedMessagesAreReadBackInOrderWithTheirRoles() {
		memory.saveAll(alice, List.of(new UserMessage("What can I make with fire?"),
				new AssistantMessage("Try fire + water.")));

		assertThat(memory.findByConversationId(alice))
				.extracting(Message::getMessageType, Message::getText)
				.containsExactly(tuple(MessageType.USER, "What can I make with fire?"),
						tuple(MessageType.ASSISTANT, "Try fire + water."));
	}

	@Test
	void savingReplacesTheStoredConversation() {
		memory.saveAll(alice, List.of(new UserMessage("first"), new AssistantMessage("first reply")));

		memory.saveAll(alice, List.of(new UserMessage("second"), new AssistantMessage("second reply")));

		assertThat(memory.findByConversationId(alice)).extracting(Message::getText)
				.containsExactly("second", "second reply");
	}

	/** reason: guard; a delete that ignores the user would wipe bob's conversation. */
	@Test
	void savingOneConversationLeavesOtherUsersUntouched() {
		String bob = conversationOf(users.saveAndFlush(new User("bob", HASH, Role.USER)));
		memory.saveAll(bob, List.of(new UserMessage("bob asks"), new AssistantMessage("bob's reply")));

		memory.saveAll(alice, List.of(new UserMessage("alice asks"), new AssistantMessage("alice's reply")));

		assertThat(memory.findByConversationId(bob)).extracting(Message::getText)
				.containsExactly("bob asks", "bob's reply");
		assertThat(memory.findByConversationId(alice)).extracting(Message::getText)
				.containsExactly("alice asks", "alice's reply");
	}

	@Test
	void deletingAConversationClearsOnlyThatUser() {
		String bob = conversationOf(users.saveAndFlush(new User("bob", HASH, Role.USER)));
		memory.saveAll(alice, List.of(new UserMessage("alice asks"), new AssistantMessage("alice's reply")));
		memory.saveAll(bob, List.of(new UserMessage("bob asks"), new AssistantMessage("bob's reply")));

		memory.deleteByConversationId(alice);

		assertThat(memory.findByConversationId(alice)).isEmpty();
		assertThat(memory.findByConversationId(bob)).extracting(Message::getText)
				.containsExactly("bob asks", "bob's reply");
	}

	@Test
	void conversationIdsAreTheUsersWithStoredMessages() {
		String bob = conversationOf(users.saveAndFlush(new User("bob", HASH, Role.USER)));
		users.saveAndFlush(new User("carol", HASH, Role.USER));
		memory.saveAll(alice, List.of(new UserMessage("alice asks"), new AssistantMessage("alice's reply")));
		memory.saveAll(bob, List.of(new UserMessage("bob asks"), new AssistantMessage("bob's reply")));

		assertThat(memory.findConversationIds()).containsExactlyInAnyOrder(alice, bob);
	}

	@Test
	void onlyUserMessagesAndFinalRepliesAreStored() {
		memory.saveAll(alice, List.of(
				new SystemMessage("You are the game master."),
				new UserMessage("Combine fire and water"),
				AssistantMessage.builder().content("").toolCalls(List.of(
						new AssistantMessage.ToolCall("call-1", "function", "combine", "{\"a\":\"fire\",\"b\":\"water\"}"))).build(),
				ToolResponseMessage.builder().responses(List.of(
						new ToolResponseMessage.ToolResponse("call-1", "combine", "{\"name\":\"steam\"}"))).build(),
				new AssistantMessage("You made steam!")));

		assertThat(memory.findByConversationId(alice))
				.extracting(Message::getMessageType, Message::getText)
				.containsExactly(tuple(MessageType.USER, "Combine fire and water"),
						tuple(MessageType.ASSISTANT, "You made steam!"));
	}

	/** reason: guard; providers may send text with a tool call, which is still a tool step. */
	@Test
	void toolCallStepWithTextIsNotStored() {
		memory.saveAll(alice, List.of(
				new UserMessage("Combine fire and water"),
				AssistantMessage.builder().content("Let me combine those.").toolCalls(List.of(
						new AssistantMessage.ToolCall("call-1", "function", "combine", "{\"a\":\"fire\",\"b\":\"water\"}"))).build(),
				new AssistantMessage("You made steam!")));

		assertThat(memory.findByConversationId(alice)).extracting(Message::getText)
				.containsExactly("Combine fire and water", "You made steam!");
	}

	@Test
	void textOver4000CharactersIsStoredCutWithoutSplittingAnEmoji() {
		memory.saveAll(alice, List.of(new UserMessage("hi"), new AssistantMessage("a" + "🔥".repeat(4000))));

		assertThat(memory.findByConversationId(alice)).extracting(Message::getText)
				.containsExactly("hi", "a" + "🔥".repeat(3999));
	}

	@Test
	void textIsStoredStrippedSoACutCopyIsNeverBlank() {
		memory.saveAll(alice, List.of(new UserMessage("hi"), new AssistantMessage(" ".repeat(4001) + "Hello! ")));

		assertThat(memory.findByConversationId(alice)).extracting(Message::getText)
				.containsExactly("hi", "Hello!");
	}

	@Test
	void conversationWithNothingStoredIsEmpty() {
		assertThat(memory.findByConversationId(alice)).isEmpty();
	}

	private static String conversationOf(User user) {
		return String.valueOf(user.getId());
	}

}

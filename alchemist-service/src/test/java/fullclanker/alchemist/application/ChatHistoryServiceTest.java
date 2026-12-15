package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.model.ChatRole;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@Import(ChatHistoryService.class)
class ChatHistoryServiceTest {

	private static final String HASH = "h".repeat(60);

	@Autowired
	private ChatHistoryService chat;

	@Autowired
	private UserRepository users;

	@BeforeEach
	void createUsers() {
		users.saveAndFlush(new User("alice", HASH, Role.USER));
		users.saveAndFlush(new User("bob", HASH, Role.USER));
	}

	@Test
	void rememberedExchangeIsReadBackInOrderWithItsRoles() {
		chat.remember("alice", "What can I make with fire?", "Try fire + water.");

		assertThat(chat.historyOf("alice")).containsExactly(
				new ChatEntry(ChatRole.USER, "What can I make with fire?"),
				new ChatEntry(ChatRole.ASSISTANT, "Try fire + water."));
	}

	/** reason: guard; a read that ignores the user would show bob's messages. */
	@Test
	void historyWithNothingStoredIsEmpty() {
		chat.remember("bob", "bob asks", "bob's reply");

		assertThat(chat.historyOf("alice")).isEmpty();
	}

	@Test
	void past20MessagesOnlyTheLast20AreKept() {
		for (int i = 1; i <= 11; i++) {
			chat.remember("alice", "m" + i, "r" + i);
		}

		List<String> kept = new ArrayList<>();
		for (int i = 2; i <= 11; i++) {
			kept.add("m" + i);
			kept.add("r" + i);
		}
		assertThat(texts("alice")).isEqualTo(kept);
	}

	@Test
	void trimmingOneUsersHistoryLeavesOtherUsersUntouched() {
		chat.remember("bob", "bob asks", "bob's reply");

		for (int i = 1; i <= 11; i++) {
			chat.remember("alice", "m" + i, "r" + i);
		}

		assertThat(texts("bob")).containsExactly("bob asks", "bob's reply");
	}

	@Test
	void eachUserHasTheirOwnHistory() {
		chat.remember("alice", "alice asks", "alice's reply");
		chat.remember("bob", "bob asks", "bob's reply");

		assertThat(texts("alice")).containsExactly("alice asks", "alice's reply");
		assertThat(texts("bob")).containsExactly("bob asks", "bob's reply");
	}

	@Test
	void forgettingClearsOnlyThatUsersHistory() {
		chat.remember("alice", "alice asks", "alice's reply");
		chat.remember("bob", "bob asks", "bob's reply");

		chat.forget("alice");

		assertThat(chat.historyOf("alice")).isEmpty();
		assertThat(texts("bob")).containsExactly("bob asks", "bob's reply");
	}

	@Test
	void textOver4000CharactersIsStoredCutWithoutSplittingAnEmoji() {
		chat.remember("alice", "hi", "a" + "🔥".repeat(4000));

		assertThat(texts("alice")).containsExactly("hi", "a" + "🔥".repeat(3999));
	}

	@Test
	void textIsStoredStrippedSoACutCopyIsNeverBlank() {
		chat.remember("alice", "hi", " ".repeat(4001) + "Hello! ");

		assertThat(texts("alice")).containsExactly("hi", "Hello!");
	}

	@Test
	void unknownUserFails() {
		assertThatThrownBy(() -> chat.historyOf("nobody")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> chat.remember("nobody", "hi", "hello")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> chat.forget("nobody")).isInstanceOf(IllegalStateException.class);
	}

	private List<String> texts(String username) {
		return chat.historyOf(username).stream().map(ChatEntry::content).toList();
	}

}

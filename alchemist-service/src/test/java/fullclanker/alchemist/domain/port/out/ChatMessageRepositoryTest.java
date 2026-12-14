package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.model.ChatMessage;
import fullclanker.alchemist.domain.model.ChatRole;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@DataJpaTest
class ChatMessageRepositoryTest {

	private static final String HASH = "h".repeat(60);

	@Autowired
	private ChatMessageRepository messages;

	@Autowired
	private UserRepository users;

	@Autowired
	private JdbcTemplate jdbc;

	private User alice;

	@BeforeEach
	void createUser() {
		alice = users.saveAndFlush(new User("alice", HASH, Role.USER));
	}

	@Test
	void userMessagesAreReadBackInOrder() {
		messages.saveAndFlush(new ChatMessage(alice, ChatRole.USER, "What can I make with fire?"));
		messages.saveAndFlush(new ChatMessage(alice, ChatRole.ASSISTANT, "Try fire + water."));

		assertThat(messages.findByUser_IdOrderByIdAsc(alice.getId()))
				.extracting(ChatMessage::getRole, ChatMessage::getContent)
				.containsExactly(tuple(ChatRole.USER, "What can I make with fire?"),
						tuple(ChatRole.ASSISTANT, "Try fire + water."));
	}

	@Test
	void messageWithoutRoleIsRejectedBeforeInsert() {
		assertThatThrownBy(() -> messages.saveAndFlush(new ChatMessage(alice, null, "hi")))
				.isInstanceOf(ConstraintViolationException.class);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"", "   "})
	void messageWithoutTextIsRejectedBeforeInsert(String content) {
		assertThatThrownBy(() -> messages.saveAndFlush(new ChatMessage(alice, ChatRole.USER, content)))
				.isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void messageOf4001CharactersIsRejectedBeforeInsert() {
		assertThatThrownBy(() -> messages.saveAndFlush(new ChatMessage(alice, ChatRole.ASSISTANT, "a".repeat(4001))))
				.isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void messageOf4000EmojiIsSavedSinceAnEmojiCountsAsOneCharacter() {
		assertThatCode(() -> messages.saveAndFlush(new ChatMessage(alice, ChatRole.ASSISTANT, "🔥".repeat(4000))))
				.doesNotThrowAnyException();
	}

	@Test
	void messageWithoutUserIsRejected() {
		assertThatThrownBy(() -> messages.saveAndFlush(new ChatMessage(null, ChatRole.USER, "hi")))
				.isInstanceOf(DataAccessException.class);
	}

	@Test
	void messageInsertedWithSqlForMissingUserFails() {
		assertThatThrownBy(() -> insert(999L, "USER", "hi"))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("FOREIGN KEY constraint failed");
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "SYSTEM")
	void messageInsertedWithSqlWithoutAValidRoleFails(String role) {
		assertThatThrownBy(() -> insert(alice.getId(), role, "hi"))
				.isInstanceOf(DataAccessException.class)
				.hasMessageMatching("(?s).*(NOT NULL|CHECK) constraint failed.*");
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "")
	void messageInsertedWithSqlWithoutTextFails(String content) {
		assertThatThrownBy(() -> insert(alice.getId(), "USER", content))
				.isInstanceOf(DataAccessException.class)
				.hasMessageMatching("(?s).*(NOT NULL|CHECK) constraint failed.*");
	}

	@Test
	void messageInsertedWithSqlOf4001CharactersFails() {
		assertThatThrownBy(() -> insert(alice.getId(), "USER", "a".repeat(4001)))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("CHECK constraint failed");
	}

	@Test
	void messageInsertedWithSqlOf4000EmojiIsStoredSinceTheDatabaseCountsCharacters() {
		assertThatCode(() -> insert(alice.getId(), "USER", "🔥".repeat(4000))).doesNotThrowAnyException();
	}

	private void insert(Long userId, String role, String content) {
		jdbc.update("insert into chat_message (user_id, role, content) values (?, ?, ?)", userId, role, content);
	}

}

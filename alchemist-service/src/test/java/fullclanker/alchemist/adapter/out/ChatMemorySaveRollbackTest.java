package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.out.UserRepository;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Saves run in the adapter's own transactions here, not a test transaction. */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatMemorySaveRollbackTest {

	@TempDir
	static Path temporaryDirectory;

	@Autowired
	private ChatMemoryRepository memory;

	@Autowired
	private UserRepository users;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("rollback.db") + "?foreign_keys=true");
	}

	/** reason: guard; a delete committed on its own would leave the user with no conversation. */
	@Test
	void failedSaveKeepsTheStoredConversation() {
		String alice = String.valueOf(users.save(new User("alice", "h".repeat(60), Role.USER)).getId());
		memory.saveAll(alice, List.of(new UserMessage("first"), new AssistantMessage("first reply")));

		assertThatThrownBy(() -> memory.saveAll(alice, List.of(new UserMessage("second"), new AssistantMessage("   "))))
				.isInstanceOf(ConstraintViolationException.class);

		assertThat(memory.findByConversationId(alice)).extracting(Message::getText)
				.containsExactly("first", "first reply");
	}

}

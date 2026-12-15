package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.RememberChat;
import fullclanker.alchemist.domain.port.out.UserRepository;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Saves run in the service's own transactions here, not a test transaction. */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatHistoryRollbackTest {

	@TempDir
	static Path temporaryDirectory;

	@Autowired
	private RememberChat rememberChat;

	@Autowired
	private FindChatHistory findHistory;

	@Autowired
	private UserRepository users;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("rollback.db") + "?foreign_keys=true");
	}

	/** reason: guard; a trim committed on its own would lose the oldest exchange. */
	@Test
	void failedSaveOnAFullHistoryKeepsAllStoredMessages() {
		users.save(new User("alice", "h".repeat(60), Role.USER));
		List<String> stored = new ArrayList<>();
		for (int i = 1; i <= 10; i++) {
			rememberChat.remember("alice", "m" + i, "r" + i);
			stored.add("m" + i);
			stored.add("r" + i);
		}

		assertThatThrownBy(() -> rememberChat.remember("alice", "m11", "   "))
				.isInstanceOf(ConstraintViolationException.class);

		assertThat(findHistory.historyOf("alice")).extracting(ChatEntry::content).isEqualTo(stored);
	}

}

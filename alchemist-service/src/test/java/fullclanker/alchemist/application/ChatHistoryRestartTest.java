package fullclanker.alchemist.application;

import fullclanker.alchemist.AlchemistApplication;
import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.RememberChat;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatHistoryRestartTest {

	@TempDir
	static Path temporaryDirectory;

	@Autowired
	private RememberChat rememberChat;

	@Autowired
	private UserRepository users;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", ChatHistoryRestartTest::databaseUrl);
	}

	@Test
	void conversationSurvivesARestart() {
		users.save(new User("alice", "h".repeat(60), Role.USER));
		rememberChat.remember("alice", "What can I make with fire?", "Try fire + water.");

		try (ConfigurableApplicationContext restarted = SpringApplication.run(
				AlchemistApplication.class,
				"--spring.datasource.url=" + databaseUrl(),
				"--spring.main.web-application-type=none")) {
			assertThat(restarted.getBean(FindChatHistory.class).historyOf("alice"))
					.extracting(ChatEntry::content)
					.containsExactly("What can I make with fire?", "Try fire + water.");
		}
	}

	private static String databaseUrl() {
		return "jdbc:sqlite:" + temporaryDirectory.resolve("chat-memory.db") + "?foreign_keys=true";
	}

}

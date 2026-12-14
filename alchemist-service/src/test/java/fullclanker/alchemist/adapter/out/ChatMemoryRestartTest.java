package fullclanker.alchemist.adapter.out;

import fullclanker.alchemist.AlchemistApplication;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatMemoryRestartTest {

	@TempDir
	static Path temporaryDirectory;

	@Autowired
	private ChatMemoryRepository memory;

	@Autowired
	private UserRepository users;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", ChatMemoryRestartTest::databaseUrl);
	}

	/** reason: guard; Spring AI's in-memory default would lose the conversation on restart. */
	@Test
	void conversationSurvivesARestart() {
		String alice = String.valueOf(users.save(new User("alice", "h".repeat(60), Role.USER)).getId());
		memory.saveAll(alice, List.of(new UserMessage("What can I make with fire?"), new AssistantMessage("Try fire + water.")));

		try (ConfigurableApplicationContext restarted = SpringApplication.run(
				AlchemistApplication.class,
				"--spring.datasource.url=" + databaseUrl(),
				"--spring.main.web-application-type=none")) {
			assertThat(restarted.getBean(ChatMemoryRepository.class).findByConversationId(alice))
					.extracting(Message::getText)
					.containsExactly("What can I make with fire?", "Try fire + water.");
		}
	}

	private static String databaseUrl() {
		return "jdbc:sqlite:" + temporaryDirectory.resolve("chat-memory.db") + "?foreign_keys=true";
	}

}

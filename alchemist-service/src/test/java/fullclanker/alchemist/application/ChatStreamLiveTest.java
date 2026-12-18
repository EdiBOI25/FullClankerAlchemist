package fullclanker.alchemist.application;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.ChatEvent;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** A streamed combine on the real model. */
@SpringBootTest(properties = {
		"spring.ai.model.chat=${AI_PROVIDER:google-genai}",
		"spring.ai.google.genai.api-key=${GEMINI_API_KEY:}"})
@Import(TestPlayer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIf("fullclanker.alchemist.application.ChatServiceLiveTest#liveTestsEnabled")
class ChatStreamLiveTest {

	@TempDir
	static Path temporaryDirectory;

	@Autowired
	private SendChatMessage sendChat;

	@MockitoBean
	private ItemGenerator generator;

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url",
				() -> "jdbc:sqlite:" + temporaryDirectory.resolve("chat-stream-live.db") + "?foreign_keys=true");
	}

	// Shortcut: fixed pause for Gemini's free tier (15 requests a minute), as in ChatServiceLiveTest; drop it on a paid key
	@BeforeEach
	void pauseOnGemini(@Value("${spring.ai.model.chat}") String provider) throws InterruptedException {
		if (provider.equals("google-genai")) {
			Thread.sleep(Duration.ofSeconds(8));
		}
	}

	@Test
	void streamedCombineRunsTheToolAndReportsIt() {
		when(generator.generate(anyString(), anyString())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));

		List<ChatEvent> events = sendChat.stream(TestPlayer.USERNAME, "Please combine fire and water.", Tone.FRIENDLY)
				.collectList()
				.block(Duration.ofMinutes(2));

		assertThat(events).as("a status for the combine")
				.anySatisfy(event -> assertThat(event).isInstanceOfSatisfying(ChatEvent.Status.class,
						status -> assertThat(status.text()).startsWithIgnoringCase("combining")));
		assertThat(events).as("the combine's result")
				.anySatisfy(event -> assertThat(event).isInstanceOfSatisfying(ChatEvent.Combined.class,
						combined -> assertThat(combined.result().item().name()).isEqualTo("Steam")));
		assertThat(events).as("a reply after the tool").last().isInstanceOf(ChatEvent.Token.class);
	}

}

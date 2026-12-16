package fullclanker.ai.service;

import fullclanker.ai.dto.GeneratedItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
		"spring.ai.model.chat=${AI_PROVIDER:google-genai}",
		"spring.ai.google.genai.api-key=${GEMINI_API_KEY:}"})
@EnabledIf("liveTestsEnabled")
class ChatClientItemGeneratorLiveTest {

	@Autowired
	private ChatClientItemGenerator generator;

	@Test
	void realModelReturnsNameTagsAndEmoji() {
		GeneratedItem item = generator.generate("fire", "water");

		assertThat(item.name()).isNotBlank();
		assertThat(item.tags()).isNotEmpty();
		assertThat(item.emoji()).isNotBlank();
	}

	/** True when LIVE_TESTS=true and the selected provider's key is set. */
	static boolean liveTestsEnabled() throws IOException {
		Properties dotEnv = new Properties();
		Path file = Files.exists(Path.of(".env")) ? Path.of(".env") : Path.of("../.env");
		if (Files.exists(file)) {
			try (Reader reader = Files.newBufferedReader(file)) {
				dotEnv.load(reader);
			}
		}
		Function<String, String> env = name -> System.getenv().getOrDefault(name, dotEnv.getProperty(name));
		String key = "anthropic".equals(env.apply("AI_PROVIDER")) ? "ANTHROPIC_API_KEY" : "GEMINI_API_KEY";
		return "true".equalsIgnoreCase(env.apply("LIVE_TESTS")) && StringUtils.hasText(env.apply(key));
	}

}

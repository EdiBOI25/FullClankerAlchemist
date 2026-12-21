package fullclanker.alchemist;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class OllamaImageTagTest {

	@Test
	void qualityTestsUseComposesOllamaImage() throws IOException {
		Path compose = Path.of("..", "compose.yaml");
		assertThat(compose).as("run the tests from the alchemist-service folder").exists();

		assertThat(Files.readAllLines(compose))
				.map(String::trim)
				.filteredOn(line -> line.startsWith("image: ollama/ollama:"))
				.as("the ollama and ollama-pull services")
				.hasSize(2)
				.containsOnly("image: " + ItemSearchQualityTest.OLLAMA_IMAGE);
	}

}

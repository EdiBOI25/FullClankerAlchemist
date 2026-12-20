package fullclanker.alchemist;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class QdrantImageTagTest {

	@Test
	void testsUseComposesQdrantImage() throws IOException {
		Path compose = Path.of("..", "compose.yaml");
		assertThat(compose).as("run the tests from the alchemist-service folder").exists();

		assertThat(Files.readAllLines(compose))
				.map(String::trim)
				.filteredOn(line -> line.startsWith("image: qdrant/qdrant:"))
				.containsExactly("image: " + QdrantTestContainer.IMAGE);
	}

}

package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.FakeEmbeddingModel;
import fullclanker.alchemist.TestPlayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import static org.assertj.core.api.Assertions.assertThat;

/** Working fake embeddings, Qdrant down (the test properties point it at port 1). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@ExtendWith(OutputCaptureExtension.class)
class ItemSearchDownTest {

	@Autowired
	private MockMvcTester mvc;

	@Test
	void searchWhileQdrantIsDownReturnsServiceUnavailableProblemDetail(CapturedOutput output) {
		assertThat(mvc.get().uri("/items/search").param("q", "something hot").param("scope", "all"))
				.hasStatus(503)
				.hasContentType("application/problem+json")
				.bodyJson()
				.extractingPath("$.detail").isEqualTo("Item search is unavailable, try again later");
		assertThat(output.getAll().lines()).anyMatch(line -> line.contains("WARN")
				&& line.contains("Item search unavailable: Qdrant or Ollama failed: ")
				&& line.contains("UNAVAILABLE"));
		assertThat(output).doesNotContain("something hot");
	}

	@TestConfiguration
	static class WorkingEmbeddings {

		@Bean
		@Primary
		EmbeddingModel fakeEmbeddingModel() {
			return FakeEmbeddingModel.working();
		}

	}

}

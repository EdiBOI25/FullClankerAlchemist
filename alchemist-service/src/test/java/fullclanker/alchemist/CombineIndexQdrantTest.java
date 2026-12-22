package fullclanker.alchemist;

import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.qdrant.QdrantContainer;

import java.util.List;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** Combines over HTTP against a real Qdrant, with fake embeddings. */
@SpringBootTest(properties = "item-index.sync.enabled=false")
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@DirtiesContext
class CombineIndexQdrantTest {

	@ServiceConnection
	static final QdrantContainer QDRANT = QdrantTestContainer.QDRANT;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private ItemSearch itemSearch;

	@MockitoBean
	private ItemGenerator generator;

	@Test
	void newItemFromACombineIsIndexed() {
		itemSearch.recreate();
		assertThat(itemSearch.count()).isEqualTo(OptionalLong.of(0));
		when(generator.generate(any(), any(), any())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas")));

		assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire","b":"water"}
						"""))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$.firstDiscovery").isEqualTo(true);

		assertThat(itemSearch.count()).isEqualTo(OptionalLong.of(1));
	}

	@TestConfiguration
	static class FakeEmbeddings {

		@Bean
		@Primary
		EmbeddingModel fakeEmbeddingModel() {
			return FakeEmbeddingModel.working();
		}

	}

}

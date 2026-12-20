package fullclanker.alchemist.config;

import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import io.qdrant.client.QdrantClient;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingProperties;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.reactive.ClientHttpConnectorBuilder;
import org.springframework.boot.http.client.reactive.JdkClientHttpConnectorBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class VectorStoreContextTest {

	@Autowired
	private ClientHttpRequestFactoryBuilder<?> requestFactoryBuilder;

	@Autowired
	private ClientHttpConnectorBuilder<?> connectorBuilder;

	@Autowired
	private ConfigurableApplicationContext context;

	@Autowired
	private EmbeddingModel embeddingModel;

	@Autowired
	private OllamaEmbeddingProperties embeddingProperties;

	@Autowired
	private ChatModel chatModel;

	@Autowired
	private VectorStore vectorStore;

	@Autowired
	private ItemSearch itemSearch;

	@Test
	void embeddingsComeFromOllamaWithAllMinilm() {
		assertThat(embeddingModel).isInstanceOf(OllamaEmbeddingModel.class);
		assertThat(embeddingProperties.getModel()).isEqualTo("all-minilm");
	}

	@Test
	void ollamaAddsNoChatOrDecisionModel() {
		assertThat(chatModel).isInstanceOf(GoogleGenAiChatModel.class);
		assertThat(context.getBeanNamesForType(OllamaChatModel.class)).isEmpty();
		assertThat(context.getBeanNamesForType(DecisionModel.class)).isEmpty();
	}

	@Test
	void storeAndItemSearchUseTheModelsCollection() {
		assertThat(ReflectionTestUtils.getField(vectorStore, "collectionName")).isEqualTo("items-all-minilm");
		assertThat(ReflectionTestUtils.getField(itemSearch, "collection")).isEqualTo("items-all-minilm");
	}

	@Test
	void itemSearchIsUnavailableWhileQdrantIsDown() {
		assertThatThrownBy(itemSearch::count).isInstanceOf(ItemSearchUnavailableException.class);
	}

	@Test
	void qdrantAndOllamaClientsAreOurs() {
		assertThat(factoryOf(QdrantClient.class)).isEqualTo("vectorStoreClientConfig");
		assertThat(factoryOf(OllamaApi.class)).isEqualTo("vectorStoreClientConfig");
	}

	@Test
	void httpClientsStayOnTheJdkClient() {
		assertThat(requestFactoryBuilder).isInstanceOf(JdkClientHttpRequestFactoryBuilder.class);
		assertThat(connectorBuilder).isInstanceOf(JdkClientHttpConnectorBuilder.class);
	}

	@Test
	void bootsTaskExecutorStays() {
		assertThat(context.containsBean("applicationTaskExecutor"))
				.as("MVC async (the chat stream) needs it; any Executor bean makes Boot drop it")
				.isTrue();
	}

	private String factoryOf(Class<?> type) {
		String[] names = context.getBeanNamesForType(type);
		assertThat(names).hasSize(1);
		return context.getBeanFactory().getBeanDefinition(names[0]).getFactoryBeanName();
	}

}

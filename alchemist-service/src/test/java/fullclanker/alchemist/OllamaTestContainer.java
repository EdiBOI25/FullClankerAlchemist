package fullclanker.alchemist;

import com.github.dockerjava.api.model.Image;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.ollama.OllamaContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.util.List;

/** One Ollama container, with all-minilm, shared by every test in the JVM. */
public final class OllamaTestContainer {

	/** Same tag as compose.yaml's ollama service. */
	public static final String IMAGE = "ollama/ollama:0.40.24";

	/** The Ollama image with all-minilm pulled, committed after the first run. */
	private static final String WITH_MODEL_IMAGE =
			"fullclanker-ollama-all-minilm:" + DockerImageName.parse(IMAGE).getVersionPart();

	public static final OllamaContainer OLLAMA = start();

	private OllamaTestContainer() {
	}

	/** Ollama with all-minilm; the first run pulls the model and commits the container to a local image. */
	private static OllamaContainer start() {
		List<Image> cached = DockerClientFactory.lazyClient().listImagesCmd()
				.withReferenceFilter(WITH_MODEL_IMAGE).exec();
		if (!cached.isEmpty()) {
			OllamaContainer container = cpuOnly(new OllamaContainer(
					DockerImageName.parse(WITH_MODEL_IMAGE).asCompatibleSubstituteFor("ollama/ollama")));
			container.start();
			return container;
		}
		OllamaContainer container = cpuOnly(new OllamaContainer(IMAGE));
		container.start();
		try {
			ExecResult pull = container.execInContainer("ollama", "pull", "all-minilm");
			if (pull.getExitCode() != 0) {
				throw new IllegalStateException("ollama pull all-minilm failed: " + pull.getStderr());
			}
		} catch (IOException | InterruptedException e) {
			throw new IllegalStateException("ollama pull all-minilm failed", e);
		}
		container.commitToImage(WITH_MODEL_IMAGE);
		return container;
	}

	/**
	 * Drops the GPU request OllamaContainer adds when Docker lists an nvidia runtime, which fails to start without a GPU
	 * (e.g. Docker Desktop on WSL); runs after it, so it wins. Compose's ollama runs on the CPU too.
	 */
	private static OllamaContainer cpuOnly(OllamaContainer container) {
		return container.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withDeviceRequests(List.of()));
	}

}

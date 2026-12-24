# 18. RAG with Qdrant and Ollama

**Status:** Accepted (amends [ADR-0010](0010-microservices.md): Qdrant and Ollama replace the planned `chroma` container; amends [ADR-0014](0014-chat.md): the chat gains a `search_items` tool)

## Context
Mark 8 asks for a RAG pipeline with Spring AI and "ChromaDB (or a similar vector database)"; the teacher recommended Chroma, and any similar store is fine (ADR-0006's status line read it as required). FEATURES.md asks for search by meaning ("something hot" → fire, lava) in the player's collection or everyone's, for the AI to reuse similar existing items instead of inventing near-duplicates, for combine to keep working when the vector store is down, and for the store to be rebuilt from the DB if it's lost. [ADR-0006](0006-vectorstore-local-embeddings.md) was rejected and left the embedding model open. Embeddings must be free and work offline. The project runs on one Apple Silicon Mac with Docker Desktop, and both services use Alpine images (`eclipse-temurin:21-jre-alpine`).

Versions: Spring AI 2.1.0, Spring Boot 4.2.0 (which manages Testcontainers 2.0.5 [16]), qdrant java-client 1.18.0. The facts below were read in their code or docs on 2026-12-19; the numbers point to the sources at the end.

## Decision
- **Store: Qdrant**, not Chroma.
  - Spring AI's `ChromaVectorStore` calls Chroma while its bean is created (`getCollection`), so the app wouldn't start with Chroma down, and it keeps the collection id it got then, so a wiped Chroma breaks every call until a restart [1].
  - `QdrantVectorStore` calls Qdrant at startup only with `initialize-schema=true`, and it addresses the collection by name [2].
  - Its quirks, each covered by a test or avoided: point ids must be UUIDs [2]; `Long` metadata is stored as a String [3]; a grouped filter expression is dropped, so it matches everything (spring-ai#7440, open) [4], and we use only single `in`/`nin` filters; its gRPC client has no timeout unless we build it ourselves [2].
- **Embeddings: Ollama with `all-minilm`** (all-MiniLM-L6-v2: 384 dimensions, English, Apache-2.0) [5], in its own container. Items are generated in English, and the chat already calls tools with English names.
  - Rejected: Spring AI's Transformers model inside the JVM. Its default model downloads from GitHub's `main` branch [6]; its mean pooling runs on DJL's PyTorch engine [6], which downloads libtorch at the first embedding unless a native jar is bundled [7]; and DJL's tokenizer picks its native library by OS and CPU only, with no musl variant, and fails on Alpine [8]. A glibc base image with the model and libtorch bundled would avoid all three, at the cost of bigger images and per-platform build steps; a stock Ollama container is simpler.
  - Rejected: `bge-m3` (multilingual, about 1.2 GB [18]): non-English search isn't needed yet.
- **Containers and ports** (compose):
  - `qdrant`, pinned to the latest `v1.19.x` patch: Spring AI tests against 1.18.0, and the 1.18 client counts a server more than one minor version away as incompatible (its check only logs a warning) [9].
  - `ollama`, pinned to a fixed tag, with `OLLAMA_KEEP_ALIVE=-1` so the model stays loaded [13].
  - `ollama-pull`, a one-shot service that pulls `all-minilm` into Ollama's volume (`/root/.ollama` [19]) once Ollama is healthy, so later starts work offline; nothing depends on it.
  - Host ports on 127.0.0.1 only: 2504 → Qdrant's REST API and dashboard (6333), 2505 → its gRPC (6334), 2506 → Ollama (11434). Qdrant runs without an API key, Ollama's API pulls and runs any model a caller names [10], and a port published without an address is reachable from outside the host [11].
  - Healthchecks: bash's `/dev/tcp` for Qdrant (its image has no curl or wget [12]), `ollama list` for Ollama (both checked by hand in #110).
- **Qdrant or Ollama down:** the app still starts and serves. Combine generates without similar items (WARN), search answers 503, and the chat's `search_items` returns an error to the model. So:
  - `spring.ai.ollama.init.pull-model-strategy=never`, already the default but set explicitly (any other value calls Ollama while the embedding model is created [14]), and Qdrant `initialize-schema=false`;
  - our own `QdrantClient` with `checkCompatibility=false` (its version check calls Qdrant when the client is built, with no deadline [9]);
  - compose `depends_on` only orders startup;
  - no health indicators for either: a down store would mark a working service unhealthy.
- **Timeouts:** Qdrant 2 s per call; Ollama connect 2 s, read 10 s; no retries. `config` builds the `QdrantClient` and `OllamaApi` beans from their connection details, so Testcontainers' `@ServiceConnection` still reaches them [2][17].
- **Index:** one point per item, with id `UUID.nameUUIDFromBytes("item:<id>")`, text `"<name>: <tag1>, <tag2>"` and metadata `itemId` as a String. The collection is named after the model (`items-all-minilm`, 384 dimensions, cosine), so a model change starts a fresh collection. `ItemSearch` (`port.out`) is implemented by `QdrantItemSearch`, the only adapter class with Spring AI vector or Qdrant types; `config` wires the clients. The reconcile is the `port.in` `SyncItemIndex`, and search is `SearchItems`, both implemented in `application`.
  - A new item is indexed right after its combine's transaction commits, never inside one ([ADR-0012](0012-sqlite-immediate-transactions.md)); a failure logs a WARN.
  - A reconcile runs once the app is ready, then every 5 min, on one thread. When Qdrant's count differs from the DB's, or the collection is missing, it first embeds a probe text (if Ollama fails, the old collection stays), then drops and recreates the collection and adds every item. That rebuilds a lost store, adds items whose indexing failed and removes points left from a deleted DB.
- **Search:** `GET /items/search?q=&scope=`, with `q` 1–100 characters and `scope` `mine` (default) or `all`. It returns up to 5 items, best first, each with a `score`, at or above `search.min-score`, calibrated by tests on the real model. `scope=mine` filters inside Qdrant on the player's item ids. The chat tool `search_items(query, scope)` returns the same matches, each with `owned`. Queries are never logged, and an observation convention drops the query text Spring AI 2.1.0 puts on every search span [15], so it doesn't reach Zipkin.
- **Similar items (the augmentation step):** for a new pair, combine searches with both inputs in stored form (`"fire: hot; water: liquid"`) over all items except the two inputs and the items no recipe makes any more (their deleted recipes were bad results; base items stay), and sends the top 5 names at or above `search.similar-min-score` to `ai-service` as `similar` (optional; at most 5 names of 1–50 characters). The prompt then asks to reuse one only if it clearly is the result; reuse goes through the existing name match. Known pairs never search.
- **No rate limit on search:** a query costs one short embedding, the same exposure as chat ([ADR-0017](0017-chat-streaming.md)).
- **Tests:** Qdrant adapter tests on Testcontainers (compose's pinned image) with a fake `EmbeddingModel` run in every `verify`; search-quality tests on a real Ollama with `all-minilm` run with `OLLAMA_TESTS=true` and set `search.min-score` and `search.similar-min-score`; live AI tests stay under `LIVE_TESTS`.

## Consequences
- `./mvnw verify` needs Docker running, and its first run pulls the Qdrant and Testcontainers images; `OLLAMA_TESTS` also pulls the Ollama image and the model. The first `docker compose up` needs internet to pull the model; after that everything runs offline.
- In the worst case a new-pair combine takes up to about 28 s longer (12 s Ollama, its 2 s connect plus 10 s read, and 2 s Qdrant for the similar items, and the same again to index the result), and each `search_items` call up to about 14 s. A chat message (5 tool calls, 1 combine, ADR-0014) can then take about 84 s longer: from about 360 s to about 444 s. Normally all of these take milliseconds.
- During a rebuild, which takes seconds, search may answer 503 or return fewer results, and a combine may skip the similar items. An item indexed meanwhile can be lost until the next run, which adds it back because the counts differ. Drift that leaves the counts equal (a missing item and a stale point at once) isn't noticed until the counts differ again.
- Search and similar items have separate thresholds, `search.min-score` (0.32) and `search.similar-min-score` (0.44), because one value can't serve both: in the quality tests, "something hot" finds Lava at only 0.372, while the unrelated Cloud scores 0.408 for fire + earth. The app doesn't start if the second is below the first.
- An item whose recipes were all deleted is never offered as similar, so the AI may invent a near-duplicate of it, e.g. Magma when Lava already exists.
- REST search understands English queries only; the chat translates. A multilingual model would get a new collection and a re-index through the collection-per-model rule.
- Qdrant's Spring AI quirks stay inside `QdrantItemSearch`; a fix for spring-ai#7440 doesn't change our filters.

## Sources (read 2026-12-19)
1. Spring AI v2.1.0, `vector-stores/spring-ai-chroma-store/.../ChromaVectorStore.java`: `afterPropertiesSet`, `requireCollectionId`
2. Spring AI v2.1.0, `vector-stores/spring-ai-qdrant-store/.../QdrantVectorStore.java`: `UUID.fromString` ids, `Distance.Cosine`, `setScoreThreshold`, `afterPropertiesSet`; `auto-configurations/vector-stores/spring-ai-autoconfigure-vector-store-qdrant`: `QdrantClient` from `QdrantConnectionDetails`
3. Spring AI v2.1.0, `QdrantValueFactory.java`: `Long` stored as its String value
4. https://github.com/spring-projects/spring-ai/pull/7440, "Keep parenthesized groups in Qdrant filters" (open)
5. https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2 (`hidden_size` 384, Apache-2.0); https://ollama.com/library/all-minilm
6. Spring AI v2.1.0, `models/spring-ai-transformers/.../TransformersEmbeddingModel.java` (default model and tokenizer URIs on `main`, `NDManager` mean pooling) and its `pom.xml` (`ai.djl.pytorch:pytorch-engine`)
7. DJL v0.36.0, `engines/pytorch/pytorch-engine/README.md`: "By default, DJL will download the PyTorch native libraries"
8. DJL v0.36.0, `extensions/tokenizers/.../jni/LibUtils.java`: the native library is chosen by the platform classifier (OS and CPU); https://github.com/deepjavalibrary/djl/issues/2946, "libtokenizers.so problems on alpine" (closed; an older DJL)
9. qdrant java-client v1.18.0, `QdrantGrpcClient.java`: `build()` checks versions when `checkCompatibility` is on, and a server is compatible only if the "minor version difference" is at most 1; Spring AI v2.1.0 `QdrantImage.java` (`qdrant/qdrant:v1.18.0`) and root `pom.xml` (`qdrant.version` 1.18.0)
10. Ollama `docs/api.md`, "Pull a Model" (`POST /api/pull`)
11. Docker docs, `manuals/engine/network/port-publishing.md`: "Publishing container ports is insecure by default"
12. Qdrant v1.19.2 and v1.20.4 `Dockerfile`: runtime image `debian:13-slim` with only ca-certificates, tzdata and libunwind8 added
13. Ollama `docs/faq.mdx`: `OLLAMA_KEEP_ALIVE`, `-1` keeps models loaded
14. Spring AI v2.1.0, `models/spring-ai-ollama/.../OllamaEmbeddingModel.java`: `initializeModel` unless `PullModelStrategy.NEVER`; `OllamaInitializationProperties.java`: `NEVER` is the default
15. Spring AI v2.1.0, `spring-ai-vector-store/.../DefaultVectorStoreObservationConvention.java`: `queryContent` adds `db.vector.query.content`
16. `spring-boot-dependencies-4.2.0.pom`: `testcontainers.version` 2.0.5
17. Spring AI v2.1.0, `auto-configurations/models/spring-ai-autoconfigure-model-ollama/.../OllamaConnectionDetails.java` and `spring-ai-spring-boot-testcontainers/.../ollama/OllamaContainerConnectionDetailsFactory.java`
18. https://ollama.com/library/bge-m3 (1.2 GB)
19. Ollama `docs/docker.mdx`: `-v ollama:/root/.ollama`

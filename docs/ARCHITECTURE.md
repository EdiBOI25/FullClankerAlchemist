# Architecture

Microservices, why: [ADR-0010](adr/0010-microservices.md). `alchemist-service` is hexagonal (ports & adapters), why: [ADR-0004](adr/0004-hexagonal-architecture.md).

> Target design: services, ports and flows for later phases ([PLAN.md](PLAN.md)) are listed here before they exist.

## Services

| Service | Contains | Calls |
|---|---|---|
| `alchemist-service` | game, users, security, REST, chat, SQLite DB | `ai-service`, `qdrant`, `ollama`, Iconify, AI provider (chat) |
| `ai-service` | item generation (`POST /generate`), internal only | AI provider |
| `mcp-server` | MCP tools for AI clients | `alchemist-service` REST, forwarding the `Authorization` header |
| `qdrant` | vector store (stock image) | – |
| `ollama` | embedding model `all-minilm` (stock image; `ollama-pull` fetches the model once) | – |
| `zipkin` | trace viewer (stock image) | – |

```
MCP client ──► mcp-server ──► alchemist-service ──► ai-service ──► Gemini / Anthropic
Postman ─────────────────────►   │  │  │  │
                                 │  │  │  └──► Gemini / Anthropic (chat)
                                 │  │  └──► ollama (embeddings), qdrant (vectors)
                                 │  └──► Iconify
                                 └──► SQLite (volume)
alchemist-service, ai-service, mcp-server ──► zipkin (traces)
```

Observability and resilience: [ADR-0010](adr/0010-microservices.md).

## Ports

| Port | Service | Published by compose |
|---|---|---|
| 2500 | `alchemist-service` | yes |
| 2501 | `ai-service` | no, internal (`alchemist-service` calls it on 2501) |
| 2502 | `mcp-server` | planned, on 127.0.0.1 only |
| 2503 | Zipkin UI | yes, mapped to its internal 9411 |
| 2504 | Qdrant REST API and dashboard | on 127.0.0.1 only, mapped to its internal 6333 |
| 2505 | Qdrant gRPC | on 127.0.0.1 only, mapped to its internal 6334 (for IntelliJ runs) |
| 2506 | Ollama | on 127.0.0.1 only, mapped to its internal 11434 (for IntelliJ runs) |
| 2507–2509 | spare | |

## Folder structure

```
compose.yaml                  all containers
pom.xml                       lists the modules
alchemist-service/            hexagonal
├── Dockerfile, pom.xml
└── src/main/java/fullclanker/alchemist/
    ├── domain/
    │   ├── model/            JPA entities and their enums, plus ChatTurn (a chat message's tool state, not stored)
    │   ├── dto/              records passed through the API and the ports, validation constraints, enums like Scope and Tone
    │   ├── exception/        domain exceptions
    │   └── port/
    │       ├── in/           one interface per use case the adapters call
    │       └── out/          Spring Data repositories and interfaces to outside services
    ├── application/          services implementing port.in
    ├── adapter/
    │   ├── in/               REST controllers, their exception handler, GameTools (the chat model's tools)
    │   └── out/              port.out implementations for outside services (ai-service, the chat model, Qdrant and Ollama; planned: Iconify)
    ├── config/               wiring, security, seeders, the item index scheduler, SQLite dialect, AI provider checks
    └── AlchemistApplication
ai-service/                   plain folders
├── Dockerfile, pom.xml
└── src/main/java/fullclanker/ai/
    ├── controller/           POST /generate and its exception handler
    ├── service/              item generation through ChatClient
    ├── dto/, exception/      request and response records, the generation failure
    ├── config/               AI provider check and client settings
    └── AiApplication
mcp-server/                   plain folders
├── pom.xml                   (planned: Dockerfile)
└── src/main/java/fullclanker/mcp/
    ├── tool/                 MCP tools that call alchemist-service's REST API, and ToolCall, which every tool runs through
    ├── dto/, exception/      copies of alchemist's JSON, bad tool input
    ├── config/               security and login check, MCP transport, RestClients to alchemist-service
    └── McpApplication
```

`src/test/java` mirrors `src/main/java` in every module. The tree says what goes where; the class names are in the code.

## alchemist-service layers

| Layer | Package | Contains | May depend on |
|---|---|---|---|
| Domain | `domain` | entities (`model`), DTO records (`dto`), exceptions (`exception`), ports (`port.in`, `port.out`) | nothing |
| Application | `application` | services implementing `port.in` | `domain`; another service only through its `port.in` |
| Adapters | `adapter.in`, `adapter.out` | REST, chat / ai-service, AI provider (chat), Qdrant and Ollama, Iconify | `application`, `domain` |
| Config | `config` | wiring, security | everything |

**Dependency rule:** `adapter → application → domain`. `domain` never imports `application` or `adapter`. `application` knows nothing about HTTP, chat or MCP.

- **in** = the outside calls the service (Postman, chat, `mcp-server`); another service may call a `port.in` too.
- **out** = the service calls the outside (DB, `ai-service`, AI provider (chat), Qdrant and Ollama, Iconify).

| Port | Direction | Implemented by |
|---|---|---|
| `CombineItems` | in | `CombineService` |
| `FindItems` | in | `ItemService` |
| `FindRecipes` | in | `RecipeService` |
| `DeleteRecipe` | in | `RecipeService` |
| `CreateUser`, `FindUserId` | in | `UserService` |
| `FindChatHistory`, `RememberChat`, `ForgetChat` | in | `ChatHistoryService` |
| `SendChatMessage` | in | `ChatService` |
| `SyncItemIndex` | in | `ItemIndexService` |
| `SearchItems` | in | `ItemSearchService` |
| `ItemRepository`, `TagRepository`, `RecipeRepository`, `UserRepository`, `UserItemRepository`, `ChatMessageRepository` | out | Spring Data (generated) |
| `ItemGenerator` | out | `HttpItemGenerator` (calls `ai-service`) |
| `ItemSearch` | out | `QdrantItemSearch` (Qdrant through Spring AI's `VectorStore` and the `QdrantClient`, embeddings by Ollama) |
| `IconProvider` | out | `IconifyIconProvider` |
| `ChatAssistant` | out | `ChatClientAssistant` (calls the AI provider through Spring AI's `ChatClient`) |

## Database

SQLite file owned by `alchemist-service`, see [ADR-0001](adr/0001-sqlite-database.md). Hibernate generates the schema from the entities, foreign keys enforced, see [ADR-0008](adr/0008-hibernate-generated-schema.md). `hibernate.default_batch_fetch_size=100` loads lazy associations in batches, so listing recipes takes a few queries instead of one per item, user and tag set.

| Table | Columns |
|---|---|
| `item` | id, name (unique, case-insensitive), emoji, icon_url, discovered_by → user |
| `tag` | id, name (unique, lowercase) |
| `item_tag` | item_id → item, tag_id → tag |
| `recipe` | id, item_a_id → item, item_b_id → item, result_id → item, discovered_by → user |
| `user` | id, username (unique, case-insensitive), password (bcrypt), role |
| `user_item` | user_id → user, item_id → item |
| `chat_message` | id, user_id → user, role (`USER` or `ASSISTANT`), content (1–4000 characters) |

- Only the 4 base items are seeded (fire, water, earth, air); every new user gets them. Every other item is created when first discovered.
- Items, tags and recipes are shared; `user_item` is each user's collection ([ADR-0011](adr/0011-accounts-and-per-user-collections.md)).
- A recipe pair is stored ordered (`item_a_id ≤ item_b_id`) and is unique, so `A + B = B + A`. Combining an item with itself is allowed.
- Several recipes can lead to the same item (`fire + water` and `lava + water` → Steam).
- `scope=mine` recipes: both inputs and the result are in the user's collection.
- Every transaction starts with `BEGIN IMMEDIATE`, so concurrent writers queue (up to 3 s) instead of failing at once with `SQLITE_BUSY` ([ADR-0012](adr/0012-sqlite-immediate-transactions.md)).

**Vector store** (`qdrant` container, embeddings by `ollama` with `all-minilm`): one point per item, id `UUID.nameUUIDFromBytes("item:<id>")`, text `"name: tag1, tag2"`, metadata `itemId` as a String, in a collection named after the model (`items-all-minilm`). A new item is indexed after its combine commits; a reconcile at startup and every 5 min rebuilds the collection from the DB when the counts differ. `scope=mine` searches filter on the user's item ids. Details: [ADR-0018](adr/0018-rag-qdrant-ollama.md).

## Combine flow

A logged-in user combines `fire + water`:

```
CombineController (adapter.in)
  → CombineItems.combine(user, fire, water)          port.in
    → CombineService (application)
      1. both items in the user's collection? else error
      2. order the pair (a ≤ b)
      3. RecipeRepository: pair known? → go to 7;
         else count it towards the user's daily cap of new pairs (reached → 429)
      4. ItemSearch: find similar existing items       port.out → ollama, qdrant
      5. ItemGenerator: ask for the result,            port.out → ai-service → AI provider
         sending the similar items' names
         (ai-service validates name, emoji and tags with Bean Validation and retries once on a failure or an invalid result;
          alchemist-service validates the reply again; unreachable → retry once; other failures → 502)
      6. in one transaction, after the AI call: pair saved meanwhile? → go to 7;
         reuse the item if the name exists, else save it (discovered_by, icon via IconProvider);
         save the recipe (discovered_by)
      7. add the result to the user's collection,
         return it with newForUser and firstDiscovery
      8. after the transaction: index a newly created item   port.out → ollama, qdrant
```

Users arrive in the accounts phase (until then the collection is every item), steps 4 and 8 in the RAG phase, the daily cap in the MCP phase ([ADR-0019](adr/0019-mcp-server.md)) and icons in the last phase. Fallbacks: `ai-service` down → known pairs still work, new pairs return 503 and don't count towards the cap; Qdrant or Ollama down → steps 4 and 8 are skipped (the reconcile indexes the item later); Iconify down → emoji. Why generate once: [ADR-0003](adr/0003-generate-combinations-once.md).

## Chat and MCP

- `POST /chat {message, tone}` → `ChatController` (adapter.in) → `SendChatMessage` → `ChatService` (application) → `ChatAssistant` → `ChatClientAssistant` (adapter.out): one `ChatClient` call with `GameTools` (which call `port.in`; `config` hands them over as tool callbacks) and a `ChatTurn` in the tool context (the user, the call limits, the combine results). The tone and the username go into the system prompt; replies are capped at 500 tokens; a model failure → 502. Details: [ADR-0014](adr/0014-chat.md), [ADR-0016](adr/0016-chat-model-through-ports.md).
- Streaming: with `Accept: text/event-stream`, the same path runs through `SendChatMessage.stream` → `ChatAssistant.stream` (Spring AI's streamed call) and answers with server-sent events: `token`s, a `status` per accepted tool call (reported through the `ChatTurn`), `combined`, then `done`, or `error` on a failure. Details: [ADR-0017](adr/0017-chat-streaming.md).
- Memory: each user's last 20 messages live in `chat_message`. `ChatService` reads and saves them through `FindChatHistory` and `RememberChat` (`ChatHistoryService`), not Spring AI's chat-memory types, and saves the message and reply only after a successful reply, so a failed message stores nothing. `DELETE /chat` clears the caller's messages through `ForgetChat`; `ChatController` lets one chat request per user run at a time (409 otherwise). Details: [ADR-0015](adr/0015-chat-memory-through-ports.md).
- Search by meaning: `GET /items/search` and the chat's `search_items` tool → `SearchItems` → `ItemSearch` (Ollama embeds the query, Qdrant finds the nearest items). Details: [ADR-0018](adr/0018-rag-qdrant-ollama.md).
- `mcp-server`: `/mcp` in Spring AI's `STATELESS` mode. Spring Security checks every request's HTTP Basic login with `GET /auth/me`; then `AlchemistTools` (`list_items`; planned: `get_recipes`, `combine`, `search_items`) call `alchemist-service`'s REST API with the same `Authorization` header, so they act as that user. Every tool runs through `ToolCall`, which turns failures into errors the client may read and logs one line per call. Details: [ADR-0019](adr/0019-mcp-server.md).

## Prompts

Prompt text lives in `src/main/resources/prompts/` of the service that calls the model (`ai-service`: combine, `alchemist-service`: chat), one StringTemplate file per role: `<feature>-system.st` (who the model is, the rules) and `<feature>-user.st` (the input, with `{placeholders}`). A variant of a prompt gets a suffix: `item-generator-user-similar.st` is the combine input when there are similar items to offer.

- Don't describe the output format: `.entity(...)` appends the JSON schema.
- Escape literal `{` `}` (StringTemplate syntax).
- Chat has no user template: the message is sent as it is. A user text without params isn't rendered, so `{` `}` in a message are safe.

## Decisions

All decisions are in [`adr/`](adr/).

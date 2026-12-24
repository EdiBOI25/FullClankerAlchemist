# Plan

A general guide on where to go next, not a list of every GitHub issue. Work is split into phases; issues are filed one phase at a time: finish a phase, then file the next one's issues. Tick items as they're done and change the plan only when the direction changes. Extra issues (fixes, chores) aren't listed here.

Every item validates all its inputs and tests every behaviour, failure paths included. Teacher's requirements: [FEATURES.md](FEATURES.md#project-requirements).

## Phase 1 – Data model
- [x] #3 feat: `Item` and `Tag` entities and repositories (item names unique ignoring case, tags lowercase, data kept across restarts)
- [x] #4 feat: `Recipe` entity and repository (pair stored ordered and unique, lookup by pair)
- [x] #5 feat: seed fire, water, earth and air at startup, without duplicating them on restart

## Phase 2 – Read API
- [x] #13 feat: `GET /items`
- [x] #14 feat: `GET /items?tag=` to filter by one or more tags
- [x] #15 feat: `GET /recipes`

## Phase 3 – Combine
Validation with Bean Validation; tests mock `ItemGenerator` with Mockito.
- [x] #19 chore: load `.env` and configure Gemini (default) and Anthropic, picked by `AI_PROVIDER`
- [x] #20 feat: `ItemGenerator` port and Spring AI generator (returns name, tags and emoji; fantasy and sci-fi items allowed)
- [x] #21 feat: `CombineService` returns a known recipe (A+B = B+A, an item can combine with itself)
- [x] #22 feat: reject items that aren't in the collection
- [x] #23 feat: an unknown pair generates a new item and saves the recipe
- [x] #24 feat: validate the AI result (name and at least one tag), retry once, then return an error
- [x] #25 feat: reuse an existing item when the names match, ignoring case
- [x] #26 feat: `POST /combine {a, b}` (errors as `ProblemDetail`)

## Phase 4 – Microservices, Docker, observability, resilience
- [x] #39 refactor: move the app into `alchemist-service/` with a root `pom.xml` (pure `git mv` first), then rename it to `fullclanker.alchemist`
- [x] #40 feat: `ai-service` with `POST /generate` (generator, prompts, validation and retry copied from `alchemist-service`; #41 removes the originals)
- [x] #41 feat: `HttpItemGenerator` calls `ai-service`: timeout longer than `ai-service`'s worst case, retry only when it can't be reached; known pairs still combine when it's down, new pairs return 503
- [x] #45 fix: AI call outside the DB transaction; concurrent first tries of a pair or a name return the saved result
- [x] #42 chore: a Dockerfile per service and `compose.yaml` (DB on a volume, `ai-service` internal only)
- [x] #43 feat: Actuator health and metrics in every service, used by compose healthchecks
- [x] #44 feat: tracing and app logs across services (trace id in the logs), Zipkin in compose
- [x] #46 docs: AGENTS.md, README and ARCHITECTURE for the new layout and `docker compose up`

## Phase 5 – Accounts and per-user collections
- [x] #57 docs: ADR-0013 security details (CSRF, sessions, username and password rules)
- [x] #58 feat: `User` entity with roles (`USER`, `ADMIN`), admin account from `.env`
- [x] #59 feat: login required on every endpoint (HTTP Basic)
- [x] #60 feat: sign up, login, logout and `/auth/me`
- [x] #61 feat: `user_item`: every user gets the 4 base items, combines only their own items and sees them by default
- [x] #62 feat: `scope=mine|all` for items and recipes (e.g. `GET /recipes?scope=all&item=iron`)
- [x] #63 feat: `discovered_by` on items and recipes
- [x] #64 feat: combine returns `newForUser` and `firstDiscovery`
- [x] #65 feat: admin-only `DELETE /recipes/{id}` (recipes expose their id)

## Phase 6 – Chat
- [x] #77 docs: ADR-0014 chat details (tools, limits, memory, streaming)
- [x] #79 feat: `GameTools` (`list_items`, `get_recipes` and `combine` with `scope`, acting as the logged-in user)
- [x] #80 feat: `POST /chat {message, tone}` using `GameTools` (tone `FRIENDLY`, `SERIOUS` or `WIZARD`)
- [x] #81 feat: chat memory per user (JPA store, `DELETE /chat`, one message at a time)
- [x] #82 test: AI-judged tests (Spring AI evaluators) for the generation and the chat, live only
- [x] #83 feat: stream chat replies as server-sent events

## Phase 7 – RAG with Qdrant and Ollama
- [x] #109 docs: ADR-0018 RAG with Qdrant and Ollama (store, embedding model, ports, index, search, similar items)
- [x] #110 chore: Qdrant and Ollama in compose
- [x] #111 feat: keep a Qdrant index of every item, base items included, rebuilt from the DB when it drifts
- [x] #112 feat: index a new item when a combine creates it
- [x] #113 feat: `GET /items/search?q=&scope=` (e.g. "something hot")
- [x] #114 feat: `search_items` tool for chat
- [x] #115 feat: `ai-service` can reuse a similar existing item
- [x] #116 feat: combine sends similar items to `ai-service`; combine still works when Qdrant or Ollama is down

## Phase 8 – MCP server
- [x] chore: spike: can an MCP tool read the request's `Authorization` header? (yes, [ADR-0019](adr/0019-mcp-server.md))
- [x] #127 docs: ADR-0019 MCP server and the daily cap on new pairs
- [ ] #128 feat: daily cap on new pairs per user (REST, chat and MCP)
- [ ] #129 feat: `mcp-server` with login and `list_items`, forwarding the `Authorization` header
- [ ] #130 feat: `get_recipes`, `search_items` and `combine` over MCP
- [ ] #131 chore: `mcp-server` in compose
- [ ] #132 docs: README section on playing from Claude Code and Postman, and a full check by hand

## Phase 9 – Icons (optional)
- [ ] feat: `IconProvider` port and `IconifyIconProvider`, saving `icon_url`
- [ ] feat: fall back to the emoji when Iconify fails or times out

## Not planned
- Drag-and-drop website (belongs in a frontend repo)
- Reset game, a hint system (beyond the chat's labelled guesses), Openverse photos
- CI
- `user_recipe` table, personal access tokens or OAuth for MCP clients, gateway, circuit breaker
- Rate limiting (search and chat; [ADR-0018](adr/0018-rag-qdrant-ollama.md))

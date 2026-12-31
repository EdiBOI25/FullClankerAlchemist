# AGENTS.md

Instructions for AI coding agents (Claude Code, Copilot, Junie, Codex) and humans.

## Project
FullClankerAlchemist: combine two items, the AI invents the result. See [README.md](README.md) and [docs/FEATURES.md](docs/FEATURES.md).

Stack: Java 21, Spring Boot 4.2, Spring AI 2.1 (Gemini or Anthropic), SQLite via JPA/Hibernate, Maven (one module per service). Modules: `alchemist-service` (package `fullclanker.alchemist`, port 2500), `ai-service` (package `fullclanker.ai`, port 2501) and `mcp-server` (package `fullclanker.mcp`, port 2502); ports in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#ports).

## Commands
- Build and test (all modules, from the repo root): `./mvnw verify` (Windows: `mvnw.cmd verify`). Needs Docker running; the first run pulls the Qdrant and Testcontainers images.
- Live AI tests: `LIVE_TESTS=true ./mvnw verify`, with the `AI_PROVIDER`'s key set. Makes about 50 real, possibly paid API calls, so ask before running. The first run also pulls the Ollama image (about 8.6 GB) and `all-minilm`.
- Search-quality tests: `OLLAMA_TESTS=true ./mvnw verify`. Free, no API key: they run `all-minilm` in an Ollama container (the first run pulls the Ollama image and the model) and set `search.min-score` and `search.similar-min-score`.
- Run: IntelliJ's run button on `AlchemistApplication` / `AiApplication` / `McpApplication`, or `./mvnw -pl alchemist-service spring-boot:run` (same with `ai-service` and `mcp-server`). Combining a new pair needs `ai-service` running; `mcp-server` needs `alchemist-service` and doesn't read `.env`. Start the vector store and the embedding model for these runs with `docker compose up -d qdrant ollama ollama-pull`.
- Run everything in Docker (`alchemist-service`, `ai-service`, Zipkin, Qdrant and Ollama; not `mcp-server` yet): `docker compose up -d --build`. Logs: [docs/LOGS.md](docs/LOGS.md). Qdrant's dashboard: http://localhost:2504/dashboard.
- Secrets: copy `.env.example` to `.env` at the repo root and fill it in.

## Architecture
`alchemist-service` is hexagonal (ports & adapters); the rules below are for it. `ai-service` (`controller`, `service`, `dto`, `config`, `exception`) and `mcp-server` (`tool`, `dto`, `config`, `exception`) use plain folders. Read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) before writing code.

- `domain`: entities, DTO records, ports (interfaces). Imports nothing from `application` or `adapter`.
- `application`: services implementing `port.in`. No HTTP, chat or MCP types.
- `adapter.in`: REST, chat. Calls `port.in` only.
- `adapter.out`: implements `port.out` (`ai-service`, Iconify, vector store).
- `config`: wiring.

**Dependency rule:** `adapter → application → domain`. Nothing enforces it automatically, so check every import you add.

- Interfaces only for ports; no interface for a single internal class.
- Decisions live in [docs/adr/](docs/adr/). Don't contradict an accepted ADR; propose a new one instead.

## Workflow
- One issue = one branch = one PR into `master`. Direct pushes to `master` are blocked.
- Branch names: `type/short-description` with `feature`, `fix`, `docs`, `chore`, `refactor`, `test`.
- Commits: `type: description` (Conventional Commits, `feat` instead of `feature`).
- Keep changes small: one slice per PR.
- Every `feat`/`fix` issue names the behaviour its tests must cover; the PR adds those tests. Never edit a failing test just to make it pass.
- Never commit `.env` or `*.db`.
- Propose a plan before larger changes. Don't push or open PRs unless asked.

Details: [CONTRIBUTING.md](CONTRIBUTING.md).

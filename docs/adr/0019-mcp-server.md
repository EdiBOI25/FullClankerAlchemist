# 19. MCP server and a daily cap on new pairs

**Status:** Accepted (amends [ADR-0010](0010-microservices.md): `mcp-server` is reachable from this machine only and its tools use `@McpTool`; amends [ADR-0013](0013-security-details.md): new pairs are capped per user)

## Context
Mark 10 asks for an MCP server. [ADR-0010](0010-microservices.md) made it a service of its own that calls `alchemist-service`'s REST API, and [ADR-0011](0011-accounts-and-per-user-collections.md) decided it forwards the MCP client's `Authorization` header, so its tools act as that user. The protocol, the login check, the tools and the failures were left open.

An AI client can also call `combine` far more often than a person. Every new pair is a paid AI call, and its item is added for all players and never deleted.

Versions: Spring Boot 4.2.0, Spring AI 2.1.0, MCP Java SDK 2.2.0. The facts below were tested in throwaway servers or read in code and docs on 2026-12-24; the numbers point to the sources at the end.

## Decision
- **Protocol: `STATELESS`** (`spring.ai.mcp.server.protocol`), on Spring AI's WebMVC MCP server, at `/mcp`. The tools take a question and return an answer, so a session would add nothing.
  - Claude Code connects to such a server and lists its tools [1]. A tool call made by its model, and Postman, aren't tested yet; the first tool's issue checks both.
  - Fallback: `STREAMABLE`, which passed the same header test [1].
  - Rejected: `MODERN`. Its docs name only the 2026-07-28 MCP revision and don't say whether older clients can connect [2].
  - The protocol must be set: without it Spring AI picks the deprecated SSE [2].
- **Reach: 127.0.0.1:2502 only**, in compose and in IntelliJ runs. MCP clients run on the same machine, and over plain HTTP the password would cross the network with every request.
- **Login:** the game's username and password over HTTP Basic; anything else is refused.
  - Spring Security checks every request by asking `alchemist-service` (`GET /auth/me`), before any tool is listed or run. Nothing is cached, so a changed password counts at once.
  - Wrong or missing login → 401; `alchemist-service` down, too slow or answering anything unexpected → 503.
  - Tools read the header from the MCP transport context, which is filled per request: 200 parallel calls by two users never mixed [1].
- **Browsers:** any request with an `Origin` header is refused, on every path (403 with a valid login, 401 without). The MCP spec requires servers to check it [3]; MCP clients aren't web pages, so nothing is allowed. A Spring Security rule does it, because the SDK's own check covers only `POST /mcp` [1].
- **Tools:** `list_items`, `get_recipes`, `combine` and `search_items`, with the names and inputs of the chat's `GameTools`, returning what REST returns.
  - No `owned` or `notOwned` fields as in the chat: they would cost an extra REST call per tool. The model can call `list_items` with scope `mine`, and `combine` refuses items the player doesn't own.
  - Not offered: recipe deletion, sign-up, chat.
  - `@McpTool`, not `@Tool`: `@Tool` can't mark a tool as read-only, and a value it returns always counts as a success [4].
- **Errors:** every service validates its own input, so the tools check theirs with REST's limits, and the SDK first checks arguments against the tool's JSON schema.
  - Expected failures (400, 401, 404, 429, 502, 503) pass on `alchemist-service`'s own message. An unreachable or too slow `alchemist-service` gives "The game is unavailable, try again later". Anything else gives a fixed message, with the cause only in the log.
  - Tools return their errors instead of throwing: the SDK sends a thrown exception's message, and its cause's, to the client [1].
  - A call without `arguments`, which the MCP spec allows, counts as an empty one; `@McpTool` alone answers it with a `NullPointerException` text [1].
- **Timeouts:** connect 2 s; read 150 s, because the slowest new pair takes about 122 s (28 s for the vector store, [ADR-0018](0018-rag-qdrant-ollama.md), 90 s for `ai-service` and 4 s to reconnect to it). The login check waits 10 s, so a hanging `alchemist-service` gives a clear error. No retries: `config.AlchemistClientConfig` also turns off the JDK HTTP client's own, which would send a GET again if the connection drops before an answer.
- **Logs and traces:** one INFO per tool call (tool, username, ok or failed, duration), never the login, the arguments or the search text.
  - Spring's HTTP client span holds the full URL, so an observation convention drops the query string [5].
  - Two loggers stay at INFO, because lower levels print the header (Tomcat's `Http11InputBuffer`) or the whole request (the SDK's `McpSchema`) [1][6].
- **Daily cap: 1,000 new pairs per user per UTC day**, as a setting, for REST, chat and MCP alike. Past it → 429, and the chat and MCP tools pass the message on.
  - Only pairs that call the AI count. A failed AI answer counts; a try while `ai-service` can't be reached doesn't. Known pairs stay unlimited.
  - `CombineService` keeps the count in memory. It has to stop a runaway model, not enforce a budget, so a restart may reset it.
  - Rejected: no cap (it relies on nobody allowing `combine` for good in their client); 50 a day (too few to play); 50 a minute (72,000 a day, so it limits speed, not the total); a count in the database (a schema change for no real gain); a cap in `mcp-server` only (REST and chat would go around it).
- **Tests:** tools and login run against a fake `alchemist-service` over HTTP, with the SDK's own client; no AI calls. Claude Code and Postman are checked by hand.

## Consequences
- Every tool call costs two password checks in `alchemist-service`, about 75 ms each on the MacBook [1].
- The player's password sits in the MCP client's configuration. The model doesn't get it from the server, but a client that can read files could.
- Claude Code gives up after 60 s without a reply unless the server's `timeout` is raised [7]; the README has to say so. A combine it gave up on still finishes and counts, and asking again returns the saved pair.
- A call the SDK refuses (a wrong scope, a missing argument) gets the SDK's own WARN instead of our log line. A message that isn't valid MCP is logged whole at ERROR, search text included [1]; that logger stays on, because it reports real transport failures too.
- The cap is per user, so someone with many accounts can pass it; open sign-up is already accepted in [ADR-0013](0013-security-details.md). It resets at midnight UTC.
- Opening 2502 to the network needs HTTPS in front of it and a new decision.

## Sources (2026-12-24)
1. Our own tests, with Claude Code 2.1.329, curl and small Spring Boot apps that aren't kept
2. https://docs.spring.io/spring-ai/reference/mcp/server/index.html and `.../server/modern.html` (docs for 2.1.1)
3. https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http: servers "MUST validate the `Origin` header"
4. Spring AI 2.1.0, `spring-ai-mcp`, `McpToolUtils.toSharedSyncToolSpecification`: sets no tool annotations, and `isError(false)` for every returned value
5. Spring Framework 7.1.0, `DefaultClientRequestObservationConvention.requestUri`: the full URI
6. MCP Java SDK 2.2.0, `McpSchema.deserializeJsonRpcMessage`: logs `Received JSON message: {}` at DEBUG
7. https://code.claude.com/docs/en/mcp: `timeout` and `MCP_TIMEOUT`, 60 seconds by default for HTTP servers

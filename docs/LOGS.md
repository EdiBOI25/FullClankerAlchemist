# Logs

## Where
| Running with | Command |
|---|---|
| Docker Compose, from the folder with `compose.yaml` | `docker compose logs -f` (all) or `docker compose logs -f alchemist-service` (one service) |
| Docker, from anywhere | `docker logs -f fullclanker-alchemist-alchemist-service-1` (container names: `docker ps`) |
| IntelliJ or `spring-boot:run` | the Run window or the terminal |

`docker compose logs` takes service names (`alchemist-service`, `ai-service`, `zipkin`, `qdrant`, `ollama`, `ollama-pull`). Add `--tail 100` or `--since 10m` to limit the output.

## Reading a line
```
2026-11-10T12:47:04.740+02:00  INFO 14252 --- [alchemist-service] [nio-2500-exec-1] [4bf92f3577b34da6a3ce929d0e0e4736-3ad96d29321d21a8] f.a.adapter.out.HttpItemGenerator : Generated item for fire + water -> Steam (duration=130 ms)
```
Time, level, process id, `[service]`, `[thread]`, `[traceId-spanId]` (blank outside a request), logger, message.

## Following one request
- The trace id is the part before the `-`. Every log message of that request, in every service it reaches, carries it (stack-trace lines don't, so grep shows only an exception's first line):
  `docker compose logs alchemist-service ai-service | grep 4bf92f3577b34da6a3ce929d0e0e4736`
- Zipkin (http://localhost:2503): paste the trace id into the search box to see the request across the services, with timings.
- A call from an MCP client starts in `mcp-server`, which passes its trace id on: the same id finds the call in `mcp-server`, `alchemist-service` and, for a new pair, `ai-service`. `mcp-server` isn't in compose yet, so search its Run window or terminal; the `Tool call …` line shows the id.
- To pick the trace id yourself, send a `traceparent: 00-<32 hex>-<16 hex>-01` header (e.g. in Postman).

## Lines worth knowing
| Line | Meaning |
|---|---|
| `Generated item for A + B -> X (duration=… ms)` | a new pair was generated (logged by both services) |
| `Recipe N (A + B -> X) deleted by admin` | an admin deleted that recipe; the next combine of A + B asks the AI again |
| `AI result generation failed for A + B; retrying` | the AI call failed (bad key, timeout, rate limit) or returned an invalid item; `ai-service` tries once more |
| `AI service unavailable for A + B; retrying` | `alchemist-service` can't reach `ai-service` and tries once more; if that fails too, the request returns 503 |
| `New pair refused for alice: today's limit of 1000 is reached` (WARN) | that user has used today's `MAX_NEW_PAIRS_PER_DAY` new pairs (UTC; failed AI answers count too), so the AI wasn't asked: `POST /combine` answered 429, or a chat's `combine` call got an error back and the chat went on; one line per refused pair |
| `Chat message from alice (tone=…, toolCalls=…, refusedToolCalls=…, combineRan=…, outcome=ok\|failed\|cancelled, duration=… ms, streamed=true\|false)` | one chat message that passed validation (a 400, such as an unknown tone, isn't logged, nor a 409 for a second request while one runs); refusedToolCalls counts calls past the 5-call limit, combineRan is true when a combine reached the game (even if it failed); a call whose arguments couldn't be read is in neither count; streamed is true for a reply sent as server-sent events, and cancelled means its client went away before the reply was complete (nothing is stored); never the message text or the reply |
| `Chat memory cleared for alice` | `DELETE /chat` cleared that user's chat memory (a 409 isn't logged) |
| `Chat reply hit the output token cap (finishReason=…)` (WARN) | the reply was cut off at the 500-token cap and still returned (200; a streamed reply still ends with `done`); if it shows often, the cap is too low |
| `Chat failed` (WARN, with a stack trace) | the chat model failed, returned nothing or the message used more than 8 tool calls in all (Spring AI's cap); the request returned 502, and its body lists anything combined before the failure under `combined` (a streamed reply ends instead with an `error` event carrying that body, on a 200 response) |
| `Chat tool failed` (ERROR, with a stack trace) | a chat tool failed in a way the model can't fix (a bug, the database); the request returned 500 (a streamed reply: an `error` event with status 500) |
| `Chat stream failed` (ERROR, with a stack trace) | a streamed reply failed after it started for another reason, such as saving the exchange; its `error` event says 500 "Chat failed, try again later" |
| `Item index rebuilt: N items (duration=… ms)` | the Qdrant index of items was missing or its count differed from the database, so it was rebuilt from the database; checked once the app is ready, then 5 minutes after each check ends |
| `Item index rebuild skipped: …` (WARN) | the embedding model (Ollama) failed or returns vectors of the wrong size; the old index stays and the next check tries again |
| `Item index sync failed: …` (WARN; with a stack trace unless Qdrant or Ollama failed) | Qdrant, Ollama or the database failed during the check or the rebuild; the app keeps serving and the next check tries again, so it repeats at every check while Qdrant is down; also logged once when the app stops during a rebuild |
| `New item X not indexed: …` (WARN) | a combine created X, but Qdrant or Ollama failed (or the index doesn't exist yet), so search can't find X yet; the combine still returned it, and the next sync check indexes it once both are up |
| `Similar items skipped for A + B: …` (WARN) | Qdrant or Ollama failed (or the index doesn't exist yet), so the AI was asked for A + B without similar existing items; the combine went on as usual |
| `Item search: user=alice scope=MINE hits=N (duration=… ms)` | one search that worked: a `GET /items/search` that answered 200 (a 400 or a 503 isn't logged) or a chat's `search_items` call (one that got an error back isn't logged); scope is `MINE` or `ALL`, hits is the number of items returned; never the query |
| `Item search unavailable: …` (WARN) | Qdrant or Ollama failed (or the index doesn't exist yet), so `GET /items/search` answered 503, or a chat's `search_items` call got an error back and the chat went on; never the query |
| `Item search skipped point <id>: itemId is missing or not a number` (WARN) | a point in the Qdrant index has no numeric `itemId` payload, so it wasn't written by the app (which stores every item's id); search skips it and returns the other matches; the extra point makes Qdrant's count differ from the database's, so the next sync check rebuilds the index without it (unless an item is missing from the index at the same time, which leaves the counts equal) |
| `… operation failed` (ERROR, with a stack trace, logged by `io.qdrant.client.QdrantClient`) | the Qdrant client's own line for each failed Qdrant call, such as `Collection exists operation failed`; it comes with an `Item index sync failed`, a `New item X not indexed`, a `Similar items skipped` or an `Item search unavailable` WARN; for local runs start Qdrant with `docker compose up -d qdrant ollama ollama-pull` |
| `[Channel<N>: (qdrant:6334)] Failed to resolve name` (WARN, with a stack trace, logged by `io.grpc.internal.ManagedChannelImpl`) | Qdrant's host name doesn't resolve, in Docker Compose because the `qdrant` container is stopped (local runs use `localhost`, which always resolves); the Qdrant client's gRPC channel retries in the background and logs this each time, starting about a second apart and backing off to 2 minutes apart, until the name resolves again; start it with `docker compose up -d qdrant` |
| `Tool call list_items from alice (outcome=ok\|failed, duration=… ms)` | one MCP tool call (logged by `mcp-server`); failed means the client got an error: bad input such as a tag that is too long, an error from `alchemist-service`, or one of the two lines below; never the arguments or the login |
| `Tool call list_items could not reach alchemist-service: …` (WARN) | `alchemist-service` is down, took longer than 150 s or dropped the connection; the client got "The game is unavailable, try again later" |
| `Tool call list_items failed` (ERROR, with a stack trace) | `alchemist-service` answered something unexpected, such as a 500 or an unreadable body, or the tool has a bug; the client got "Something went wrong, try again later", and the stack trace starts with the cause, never the answer's text |
| `Could not check a login with alchemist-service: …` (WARN) | `mcp-server` couldn't check a login, because `alchemist-service` is down, took longer than 10 s or answered something unexpected; the request returned 503 |
| `Tool (list_items) input validation failed: …` (WARN, logged by the MCP library's `ToolInputValidator`) | the arguments don't fit the tool's schema, such as a scope other than `mine` or `all`; the client got the same text, and there is no `Tool call …` line because the tool never ran |
| `Failed to deserialize message: …` (ERROR, logged by the MCP library's `WebMvcStatelessServerTransport`) | a client sent something that isn't a valid MCP message; the request returned 400; the line can quote the whole message, search text included |
| `Dropped N spans due to ConnectException` | Zipkin isn't reachable; for local runs start it with `docker compose up -d zipkin` |
| `[SQLITE_CANTOPEN] Unable to open the database file` | the data folder isn't writable; see [SELF-HOSTING.md](SELF-HOSTING.md) step 3 |
| `Could not check credentials` | a login or Basic request couldn't look up the user (e.g. the database stayed locked); the request returns 500 |
| `ADMIN_USERNAME … belongs to a normal user` | someone signed up with the admin's name first; no admin was created |

## Log levels
With Docker Compose, add a level to `.env`, e.g. `LOGGING_LEVEL_ROOT=DEBUG` or `LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB=DEBUG` (packages only; both services get it), then run `docker compose up -d`. When you raise root or a package, three loggers stay at INFO, because at DEBUG or TRACE they would log passwords: Tomcat's `Http11InputBuffer` and Spring MVC's `ExceptionHandlerExceptionResolver` and `HandlerMethod` (pinned in `application.properties`). Spring AI's `MessageAggregator` is off in `alchemist-service`: its only line, `Aggregation Error` (ERROR), repeats every failed chat stream, which the app already logs as `Chat failed`, `Chat tool failed` or `Chat stream failed`.

`mcp-server` doesn't read `.env`: set the same variables in its run configuration or terminal. It keeps two loggers at INFO: `Http11InputBuffer`, and the MCP library's `McpSchema`, which would log every request whole, search text included.

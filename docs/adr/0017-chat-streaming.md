# 17. Chat streaming through ports

**Status:** Accepted (amends [ADR-0004](0004-hexagonal-architecture.md) on library types in `domain`; amends [ADR-0014](0014-chat.md)'s streaming lines and "one message at a time"; amends [ADR-0016](0016-chat-model-through-ports.md)'s port list and log-line order)

## Context
[ADR-0014](0014-chat.md) decided that `POST /chat` with `Accept: text/event-stream` answers with server-sent events (`token`, `status`, `combined`, `error`, `done`), and [ADR-0016](0016-chat-model-through-ports.md) put the model call behind our own ports with a blocking `reply`. A stream needs a publisher on those ports, a way for tools to report progress, and rules for errors, disconnects and the lock once the response has started. Facts that shape it (Spring AI 2.1.0, Spring Framework 7.1.0, Reactor 3.9.0, read in their code):
- Streamed tools run on Reactor's `boundedElastic` threads, not the request thread, so no request-scoped session reaches them (hence `spring.jpa.open-in-view=false` and transactional recipe reads, #83).
- Spring AI streams a tool step's text before it knows the step ends in a tool call, and reports the tool-call limit as a last text chunk, not as an error.
- Spring MVC notices a gone client only when a write fails, gives a `Flux` response no timeout, and writes no event for an error once the stream has started.
- Gemini's first model round runs on the thread that subscribes, unless the stream is moved off it.

## Decision
- **Ports.** `SendChatMessage.stream(username, message, tone)` returns `Flux<ChatEvent>`; `ChatAssistant.stream(history, message, tone, turn)` returns `Flux<String>`, the reply text. `ChatEvent` (`domain.dto`) is a sealed interface: `Token(text)`, `Status(text)`, `Combined(CombineResult)`. The JSON path keeps the blocking `send` and `reply`.
- **Reactor in `domain` (amends ADR-0004).** Following Spring's convention, `Flux` is allowed in `domain` only as the return type of these two ports. It is a one-off exception, not a precedent: any other Reactor type in `domain` needs its own ADR. `ChatService` and the adapters use Reactor operators, which the rules already allow (Reactor isn't an HTTP, chat or MCP type).
- **Tool events.** `ChatTurn` takes an optional `Consumer<ChatEvent>` (none for JSON). `GameTools` reports a status, in English, for each call it accepts with valid inputs ("looking at your items", "looking up recipes for steam", "combining fire + water"; for `combine`, only once the combine limit allows it); `addCombined` emits `Combined`. A refused call reports nothing.
- **`ChatService.stream`:**
  - reads the history before the stream starts, so a failure is an ordinary 500;
  - sends the model's tokens and the turn's events through one sink, so they keep their order;
  - keeps only the text after the last tool call (any call that reaches `GameTools`) as the reply, a rule `ChatTurn` holds next to its call counters: a tool step's text is streamed but not saved, as the JSON path doesn't return it; a blank final text fails as in the JSON path (502);
  - saves the exchange after the model's stream completes and logs one line per message, now with `outcome=ok|failed|cancelled` and `streamed=true|false`; completion, failure and cancel claim one flag, so exactly one of them logs and only completion saves.
- **`ChatClientAssistant.stream`** runs the model off the request thread, skips empty text, turns the tool-limit chunk into a 502 (its text isn't sent) and maps failures as `reply` does.
- **`ChatController`:** a second `@PostMapping("/chat")` that produces `text/event-stream`, with the same validation and lock, so 400, 401 and 409 are ordinary responses before any stream. Events: `token` (raw text), `status` (text), `combined` (`CombineResult` JSON), `error` (ProblemDetail JSON, then the stream ends) and `done` (empty data).
  - The `error` body matches the JSON path for its chat errors: 502 with `combined` for a model failure, the tool-call limit or a blank reply; 500 for a tool failure. Any other failure, an `IllegalArgumentException` included, is 500 "Chat failed, try again later", logged at ERROR. The JSON path is unchanged.
  - The lock is released before `done` or `error` is sent, on a disconnect, and when the stream can't start.
  - SSE responses send `X-Accel-Buffering: no`. Without `Accept: text/event-stream`, or with `*/*`, the JSON response as before.
- **Heartbeat:** an SSE comment every `chat.stream.heartbeat` (15 s) while a stream is open, so a gone client is noticed during a long tool call and a proxy doesn't close a silent stream.
- **Trace:** Reactor's automatic context propagation is on, so the tools, the `ai-service` call and the log line keep the request's trace id.

## Consequences
- A disconnect cancels the message: the model stream stops being consumed, Reactor interrupts a running tool, and the line says `cancelled`. A test with a stubbed `ItemGenerator` shows that an interrupted combine adds no dropped-error log; whether the real HTTP client's failure, or a tool that throws after the cancel (e.g. while waiting for a database connection), is logged at ERROR by Reactor's hook for dropped errors isn't checked. For a combine:
  - during the `ai-service` call, the call fails without a retry or a log line (Spring's JDK HTTP client reports the interrupt as an `IOException`, which `HttpItemGenerator` doesn't count as unreachable) and nothing is saved; the item `ai-service` was generating is lost;
  - while waiting for a database connection, it fails (Hikari's wait is interruptible) and nothing is saved;
  - inside its transaction, SQLite doesn't stop, so it commits: the item lands in the player's collection without a `combined` event, as when a later tool fails (ADR-0014).
- On a cancel, Spring AI closes Anthropic's HTTP stream; it doesn't close Gemini's (2.1.0), so that connection stays open, unread, until the reply ends or the 30 s call timeout. A model round already running may still be billed.
- The lock is freed once the disconnect is noticed: within about two heartbeats, since the first write after a close usually still succeeds. The cancelled message's work may still be unwinding when the next message starts, so ADR-0014's "one message at a time" holds for requests, not for work left over from a disconnect. The lock is a consistency guard, not an abuse control: sign-up is open, so one person can already chat in parallel with several accounts.
- "A cancelled stream stores nothing" holds until the reply is complete. A cancel after the save has started doesn't undo it (the line says `ok`), and a `DELETE /chat` or a new message sent right after that disconnect can run before the save commits.
- The streamed log line can come just after the lock is released (ADR-0016 had it just before).
- The client sees a tool step's text that memory doesn't keep. Text before a tool call that never reaches `GameTools` (malformed arguments) is kept as reply text.
- There's still no overall timeout (ADR-0014). Each streamed model round keeps the 30 s `ai.timeout`: both providers' SDKs apply it as OkHttp's call timeout, which covers the whole streamed response, not only its first byte; a 500-token reply streams well within it. A combine's `ai-service` call keeps its 90 s read timeout, and the heartbeat keeps the stream alive meanwhile.
- Nginx buffers proxied responses unless the app sends `X-Accel-Buffering: no`, and closes a connection silent for 60 s by default; the heartbeat keeps a stream under that. Whether Nginx Proxy Manager passes streams through is checked when the self-hosted setup is built ([SELF-HOSTING.md](../SELF-HOSTING.md)), not as part of #83.
- spring-ai#7414 (Gemini losing streamed tool calls) is still open. 2.1.0 passed a fake-server check of it, but one live stream called no tool, cause unknown (ADR-0014); #83's live test streamed a combine on Gemini 3 times on 2.1.0, and each run called the tool and replied.

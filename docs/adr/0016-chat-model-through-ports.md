# 16. Chat model call through our own ports

**Status:** Accepted (puts the model call of [ADR-0014](0014-chat.md) behind our own ports; amends the lines of [ADR-0015](0015-chat-memory-through-ports.md) on `ChatController`'s `ChatClient` call and on who calls `remember`); its port list and log-line order are amended by [ADR-0017](0017-chat-streaming.md)

## Context
Since `POST /chat` was built, `ChatController` (`adapter.in`) called Spring AI's `ChatClient` itself, so the chat broke the rule in [AGENTS.md](../../AGENTS.md) that `adapter.in` calls `port.in` only. [ADR-0015](0015-chat-memory-through-ports.md) moved memory behind ports and left this call for later.

## Decision
- The flow is `ChatController` → `SendChatMessage` (`port.in`) → `ChatService` (`application`) → `ChatAssistant` (`port.out`) → `ChatClientAssistant` (`adapter.out`) → `ChatClient`.
  - `ChatService` reads the history, creates the message's `ChatTurn`, asks `ChatAssistant`, saves the exchange only after a good reply and writes the per-message log line. It isn't transactional, so no SQLite write lock is held during the model call ([ADR-0012](0012-sqlite-immediate-transactions.md)).
  - `ChatService` reads and saves the memory through `FindChatHistory` and `RememberChat`, the `port.in`s of `ChatHistoryService`: an application service uses another only through its `port.in`, never its class. That keeps one interface per use case and no service-to-service class coupling.
  - `ChatClientAssistant` holds everything Spring AI: the system prompt, the history as Spring AI messages, the tools, the finish reasons and the model failures (`ChatFailedException` with `combined`, answered 502). A tool's own failure becomes `ChatToolFailedException` (domain), which keeps the tool's message; it still answers 500.
- `ChatTurn` moves to `domain.model`: `ChatService` creates it, `ChatClientAssistant` puts it in the tool context and `GameTools` reads it there with the key it carries. Its counting methods are public only so that `GameTools`, in another package, can call them.
- `GameTools` stays in `adapter.in`: the model calls into the game through it. It keeps Spring AI's `@Tool` annotations and `ToolContext`, as controllers keep Spring MVC's; no port carries a Spring AI type. `config` hands it to `ChatClientAssistant` as tool callbacks, so `adapter.out` never imports `adapter.in`.
- The per-user lock stays in `ChatController`. It guards HTTP requests (409), both `POST /chat` and `DELETE /chat` take it, and the streaming path of `POST /chat` (#83) can share it in the same controller.

## Consequences
- `ChatController` and `application` have no Spring AI types; switching chat libraries touches `ChatClientAssistant`, `GameTools` and `config` only.
- The per-message log line keeps its text and level, but its logger is now `ChatService`, and it's written just before the lock is released instead of just after.
- `POST /chat` still returns `ChatReply`, now through `SendChatMessage`; the tool counters stay inside `ChatService`, which logs them.

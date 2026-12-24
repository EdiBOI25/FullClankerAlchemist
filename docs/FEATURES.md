# Functional features

- [x] User starts with 4 items: water, air, fire and earth
- [x] User can sign up, log in and log out
- [x] User is able to merge two items via REST and via AI chat
- [ ] *(Optional, if website is needed)* User is able to merge two items via *drag and drop*
- [x] AI decides the result of the merge
- [x] Merging the same pair always gives the same result (A + B = B + A)
- [x] User can only merge items from their collection (an item can be merged with itself)
- [x] Each user has their own collection; items and recipes are shared, so a pair is generated once for everyone
- [x] User sees their own items and recipes by default, and can ask for everyone's (e.g. "what did others discover with iron?")
- [x] Each item and recipe shows who discovered it first
- [x] A merge says whether the item is new for the user and whether it is a first discovery (new for everyone)
- [x] Each item has one or more tags and an emoji; an Iconify icon is optional
- [x] User is able to find items via tag(s) or by meaning (e.g. "something hot" -> fire, lava), in their collection or everyone's
- [x] Chat remembers the conversation and answers in a chosen tone or role
- [x] Admin can delete a bad recipe
- [ ] User is able to play from an MCP client such as Claude Code, with the chat's tools

# Non-functional features

- [x] Allow for "unreal" items - fantasy, sci-fi etc.
- [x] AI is called only for new pairs; known pairs come from the DB, whoever tried them first
- [ ] Each user can have the AI generate at most 1,000 new pairs a day; known pairs are unlimited
- [x] No duplicate items (case-insensitive names); AI reuses similar existing items
- [x] If the AI service is down, known pairs still merge; if Qdrant or Ollama is down, merging works without similar items
- [ ] If the icon service is down, the merge still works (emoji fallback)
- [x] API keys come from environment variables, never committed
- [x] Data survives app restarts
- [x] AI result is validated before saving (name, emoji, tags); invalid or failed -> retry once, then error
- [x] Vector store can be rebuilt from the DB if it is lost
- [ ] Every input is validated where it enters a service: REST requests, AI results, calls between services, entities
- [ ] Every behaviour is tested, failure paths included; AI generation and chat are tested with a mocked model, live, and judged by an AI evaluator
- [x] Observability: health and metrics in every service, one trace per request across services (Zipkin), trace id in the logs
- [ ] Resilience: a timeout on every outbound call, retries that don't stack, fallbacks

# Project requirements

From the teacher, see [teacher-requirements.txt](teacher-requirements.txt):

- [x] **Mark 5:** Spring AI with at least one AI service; microservices architecture ([ADR-0010](adr/0010-microservices.md))
- [x] **Mark 6:** validation of at least 10 fields (we validate every input), at least 10 unit tests with at least one mocked dependency, Docker with a `compose.yaml` running several containers
- [x] **Mark 7:** context-aware, parameterized AI: chat remembers previous messages and answers in a chosen tone or role
- [x] **Mark 8:** RAG pipeline with Spring AI and Qdrant ([ADR-0018](adr/0018-rag-qdrant-ollama.md))
- [x] **Mark 9:** Spring Security: sign up, login, logout, roles ([ADR-0011](adr/0011-accounts-and-per-user-collections.md))
- [ ] **Mark 10:** MCP server ([ADR-0019](adr/0019-mcp-server.md))

Also asked for by the teacher: observability, resilience, tests of the AI generation and the chat.

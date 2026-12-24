# FullClankerAlchemist

Little Alchemy, but infinite. Start with the four base elements, combine any two, and the AI invents the result.

## How it plays
1. Start with **fire**, **water**, **earth** and **air**.
2. Pick two items and combine them: `ice + fire = water`.
3. Every new item gets a name, tags (e.g. `nature`, `liquid`, `creature`) and an icon.
4. Discovered items join your collection and can be combined further.

A combination is generated once and then remembered, so the same pair always gives the same result.

Each user can have the AI generate up to 1,000 new pairs a day (`MAX_NEW_PAIRS_PER_DAY` in `.env`); past that, `POST /combine` answers 429 until midnight UTC, and the game master gets the same message. Pairs someone already discovered are unlimited, and restarting the app resets the count.

## Run it
Needs Docker and a Gemini or Anthropic API key. On Linux, first run `mkdir -p data && sudo chown 1001 data` (the app runs as user 1001).

```bash
cp .env.example .env    # set AI_PROVIDER and its API key (ADMIN_USERNAME and ADMIN_PASSWORD are optional)
docker compose up -d --build
```

This starts both services, Zipkin, Qdrant (the vector store; dashboard at http://localhost:2504/dashboard) and Ollama (the embedding model, `all-minilm`). The first start downloads the model (about 45 MB); later starts reuse it. Running the services from IntelliJ instead? Start only the vector store and the model with `docker compose up -d qdrant ollama ollama-pull`.

Every endpoint except sign-up, login, logout and `/actuator/health` needs a login. Sign up, log in (curl keeps the session cookie in `cookies.txt`), list the four base elements, combine two, ask the game master, make it forget the chat, and log out (on Windows, use Git Bash or WSL):

```bash
curl -X POST localhost:2500/auth/signup -H "Content-Type: application/json" -d '{"username":"alice","password":"choose-a-password"}'
curl -c cookies.txt -X POST localhost:2500/auth/login -H "Content-Type: application/json" -d '{"username":"alice","password":"choose-a-password"}'
curl -b cookies.txt localhost:2500/items
curl -b cookies.txt "localhost:2500/items/search?q=something%20hot&scope=all"
curl -b cookies.txt -X POST localhost:2500/combine -H "Content-Type: application/json" -d '{"a":"fire","b":"water"}'
curl -b cookies.txt -X POST localhost:2500/chat -H "Content-Type: application/json" -d '{"message":"What can I make with fire?","tone":"wizard"}'
curl -N -b cookies.txt -X POST localhost:2500/chat -H "Accept: text/event-stream" -H "Content-Type: application/json" -d '{"message":"Combine fire and water"}'
curl -b cookies.txt -X DELETE localhost:2500/chat
curl -b cookies.txt -X POST localhost:2500/auth/logout
```

Usernames are 3–30 characters (`a-z`, `A-Z`, `0-9`, `_`, `-`), passwords at least 8. Scripts can skip the session and use HTTP Basic instead: `curl -u alice localhost:2500/items` (curl asks for the password).

Search by meaning returns up to 5 items closest to `q` (1–100 characters), best first, each with a `score` from 0 to 1; `scope` is `mine` (the default) or `all`. In Postman: `GET localhost:2500/items/search`, Params tab → `q` = `something hot` and `scope` = `all`, Authorization tab → Basic Auth with your username and password, then Send.

Chat messages are 1–300 characters; `tone` is `friendly` (the default), `serious` or `wizard`. The answer is `{reply, combined}`: `combined` holds the result when you asked the game master to combine two items, else `[]`. If the AI fails, you get a 502 that still lists under `combined` anything combined before the failure. The game master remembers the last 20 messages (yours and its replies), even after a restart, and `DELETE /chat` makes it forget them. Send one message at a time: a request sent while another of yours is running gets 409.

With `Accept: text/event-stream` (the `curl -N` line), the reply streams as server-sent events while it's written: `token` (a piece of the reply), `status` (what a tool is doing, e.g. `combining fire + water`), `combined` (a combine's result as JSON), then `done`, or a final `error` carrying a problem JSON (the 502 above when the AI fails, else a 500). Lines starting with `:` are keep-alives. Errors before the reply starts (400, 401, 409, …) come as ordinary responses. In Postman: `POST localhost:2500/chat`, Authorization tab → Basic Auth with your username and password, Headers → `Accept: text/event-stream`, Body → raw JSON `{"message":"Combine fire and water"}`, then Send; the events appear as they arrive.

- Logs and traces: [docs/LOGS.md](docs/LOGS.md), Zipkin at http://localhost:2503
- On a server: [docs/SELF-HOSTING.md](docs/SELF-HOSTING.md)
- Developing (build, tests, running from the IDE): [AGENTS.md](AGENTS.md) and [CONTRIBUTING.md](CONTRIBUTING.md)

---
*This is a collaborative college project.*

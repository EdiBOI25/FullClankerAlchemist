# Self-hosting

Both services on a Linux server with Docker Compose, behind Nginx Proxy Manager, reached over WireGuard only.

## First setup
1. Install Docker Engine with the compose and buildx plugins (Docker's official install has both).
2. Clone and configure:
   ```bash
   git clone https://github.com/EdiBOI25/FullClankerAlchemist.git
   cd FullClankerAlchemist
   cp .env.example .env
   ```
   In `.env`: set `AI_PROVIDER` and its API key. Also set `ADMIN_USERNAME` and `ADMIN_PASSWORD` (the admin, needed for metrics; rules in `.env.example`) before the first start: if someone signs up with that name first, no admin is created, only a log warning. Optional: `ALCHEMIST_PORT` (default `2500`), `ALCHEMIST_DATA_DIR` (default `./data`; must be a path starting with `./` or `/`), `MAX_NEW_PAIRS_PER_DAY` (new pairs each user can have the AI generate per UTC day, default `1000`, at least 1). After changing `.env`, run `docker compose up -d`; `docker compose restart` keeps the old values.
3. Create the data folder; the app runs as user 1001 and must own it:
   ```bash
   mkdir -p data && sudo chown 1001 data
   ```
   (Use the `ALCHEMIST_DATA_DIR` path instead if you changed it.) Skipped it? `alchemist-service` keeps restarting and `docker compose logs alchemist-service` shows `[SQLITE_CANTOPEN] Unable to open the database file`: run the command above, then `docker compose restart alchemist-service`.
4. Start:
   ```bash
   docker compose up -d --build
   ```
5. Check: `docker compose ps` shows both services running, and `curl -u admin http://localhost:2500/items` (your `ADMIN_USERNAME`, or a user you signed up; curl asks for the password) returns the base items.

## Reverse proxy (Nginx Proxy Manager)
Proxy Host: your domain, scheme `http`, forward host = the server's LAN IP (not `localhost`: inside NPM's container that is NPM itself), port `2500`. SSL: same certificate setup as your other services, Force SSL on.

Streamed chat replies (`Accept: text/event-stream`) send `X-Accel-Buffering: no`, which tells Nginx to pass them on unbuffered, and a keep-alive comment every 15 s (`chat.stream.heartbeat`), which keeps them under Nginx's default 60 s read timeout during a long combine. Not yet checked through Nginx Proxy Manager: run the README's `curl -N` line against your domain; the `token` lines should arrive one by one, not all at the end.

## Day to day
| Task | Command |
|---|---|
| Update | `git pull && docker compose up -d --build` |
| Logs | `docker compose logs -f alchemist-service` |
| Stop | `docker compose down` (data stays in `./data`) |
| Backup | `docker compose stop alchemist-service`, copy `data/alchemist.db`, `docker compose start alchemist-service` |

Containers restart on their own after a crash or reboot (`restart: unless-stopped`).

## Observability
- Logs and traces: [LOGS.md](LOGS.md). The Zipkin UI is at `http://<server>:2503`.
- Health: `docker compose ps` shows `healthy`/`unhealthy`. Metrics (admin only): `curl -u admin http://<server>:<ALCHEMIST_PORT>/actuator/metrics` (default port 2500). `ai-service` is internal only, so reach its actuator through `docker compose exec`.

## Access
WireGuard only: anyone who can reach the URL can sign up and spend the AI credits, so don't expose it to the internet. Sign-up, login, logout and `/actuator/health` are public; everything else needs the session cookie from `POST /auth/login` or HTTP Basic, and `/actuator/metrics` and `/actuator/info` need the admin. Plain HTTP exposes passwords and the session cookie, and compose publishes `ALCHEMIST_PORT` (default 2500) on every interface: use the HTTPS proxy wherever the network isn't yours (it also makes the cookie `Secure` and adds HSTS; [ADR-0013](adr/0013-security-details.md)).

# apps/web - Nexus web client (ROADMAP Phase 11)

Next.js 16 + React + TypeScript. It covers almost all of the API (ADR-073), with
light and dark themes. The look is ADR-068: plain CSS
in `src/app/globals.css` and shared parts in `src/ui`, with no UI library. The API client is generated from the checked-in contract
`docs/api/openapi.json` (ROADMAP 11.2). Design and security model: ADR-057.

## Run it locally

**To use Nexus on your own machine,** run these from the repository root (they need Docker, JDK 25
and Node 24 or later):

```bash
docker compose up -d postgres redis mailpit
scripts/local-run.sh   # http://localhost:3000, Ctrl-C stops it
```

If you already have a local database, read [backup.md](../../docs/operations/backup.md) first.
The script builds and runs the api and the web app. Both accept connections from this machine only,
and the JWT secret is new on every start. Logs go to `~/nexus-logs`.

`scripts/local-run.sh --dashboards` also starts Grafana at http://localhost:3001, with the
dashboards in the "Nexus" folder. Its containers keep running after Ctrl-C. To stop them:
`docker compose stop grafana prometheus tempo loki otel-collector alertmanager postgres-exporter redis-exporter`.

`--ai` turns on the project assistant, with small models from the Ollama on this machine. It is for
help and tests: check every answer ([ai.md](../../docs/operations/ai.md#on-your-own-machine)). The
two options can be used together.

**To develop,** run each part yourself. These commands listen on EVERY network interface, and the
`dev` profile uses a public JWT secret. Add `SERVER_ADDRESS=127.0.0.1` to the first command and
`HOSTNAME=127.0.0.1` to the last one on any network you do not trust:

```bash
# 1. the API, trusting this app as its proxy (ADR-056)
cd apps/api
NEXUS_FORWARD_HEADERS=native NEXUS_TRUSTED_PROXIES='127\.0\.0\.1|0:0:0:0:0:0:0:1' \
  ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev

# 2. the web app
cd apps/web
npm ci
NEXUS_API_URL=http://localhost:8080 NEXUS_WEB_INSECURE_COOKIES=true npm run dev   # http://localhost:3000
```

`NEXUS_WEB_INSECURE_COOKIES=true` is for plain-http local development only.
Everywhere else, cookies are `Secure`.

## How it works (ADR-057)

- **Backend-for-frontend.** The browser only talks to this app.
  - Pages are Server Components that call the API on the server.
  - Mutations are Server Actions.
  - The tokens live in `httpOnly`, `SameSite=Strict` cookies: page JavaScript
    can never read them.
- **First use.** Create an account, sign in, then create an organization and a
  project. Members need an account before they can be added. Locally, account
  e-mails arrive in Mailpit: http://localhost:8025.
- **Account links (ADR-019).** The token is in the URL fragment, which browsers
  never send. Opening a link does nothing until the person clicks the button.
- **Safe retries.** The create forms send an `Idempotency-Key` that changes only
  when the content does (`src/lib/draft.ts`).
- **Import and export (ADR-074).** The browser reads the file (`src/lib/importer.ts`) and sends the
  issues in batches. Sending one again creates nothing new. A large project is exported in parts, and each
  part says that it is not the whole project.
- **Background reads never renew the session (ADR-070).** `/notifications/count` and
  `/issues/{id}/comments` are the only paths that `src/proxy.ts` skips. The issue page reads its
  loaded comments again every 5 seconds for each loaded page, only while the tab is visible.
- **Session renewal.** `src/proxy.ts` renews the session before rendering
  (Server Components cannot set cookies). The refresh is **single-flight**
  (`src/server/refresh.ts`). The API revokes the whole session family when a
  rotated refresh token is presented twice (ADR-020), so two tabs refreshing
  at once would otherwise log the user out.
- **Entry server.** `server.mjs` sets `X-Forwarded-For` to the TCP peer
  before Next.js sees the request. `next start` passes a client-supplied
  header through untouched.
  - Behind a reverse proxy set `NEXUS_WEB_BEHIND_PROXY=true`. This app must
    then be reachable ONLY through that proxy.
- **Concurrent edits.** Edits are version-checked. On `409 version_conflict`
  the issue is reloaded and the user's changes are shown on top of the new
  version, to save again or discard. Never retried silently.
- **Realtime (ADR-058).** The browser listens to `/events/projects/{id}`
  (Server-Sent Events). The server bridges it to the API's STOMP gateway with
  the caller's token and forwards ids only.
  - The project page refreshes itself.
  - The issue page announces a change instead of resetting the editor.
- **One instance, or sticky sessions.** The single-flight state is per
  process.

## Commands

| Command | What |
|---|---|
| `npm run dev` / `npm run build` / `npm start` | develop / build / serve (through `server.mjs`) |
| `npm test` | unit tests (Vitest) |
| `npm run typecheck` / `npm run lint` | TypeScript / ESLint |
| `npm run gen:api` | regenerate `src/api/schema.ts` after an API contract change |
| `npm run check:api` | CI: fails if the generated client is stale |
| `node e2e/scale.mjs` | browser test of the pages for large organizations, on its own throwaway environment (see the file) |
| `node e2e/design.mjs` | browser test of the glass and motion styles (ADR-076) |
| `npm run e2e` | browser smoke test against a running API + web app (see `e2e/smoke.mjs`) |

## Image

`docker build -t nexus-web apps/web` produces the production image (ADR-061):
- It is the Next standalone bundle, run by `server.mjs` as uid 1000. It contains
  no package manager.
- `NEXUS_API_URL` is required.
- CI publishes it to GHCR. See `docs/operations/images.md`, which also shows how
  to run the e2e against both images.

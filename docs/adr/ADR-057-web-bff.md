# ADR-057 - The web client is a backend-for-frontend; tokens never reach the browser

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 11.1 starts the web client: login, projects and issues. Edits must
send `expectedVersion` and handle `409`.

The API issues a 15-minute JWT plus a rotating refresh token (ADR-020). Where
the browser keeps them is a security decision. The owner chose, out of three
options:
- **BFF + trusted proxy** (chosen);
- SPA with a refresh cookie set by the API;
- localStorage, which any XSS can read.

## Decision

### Shape
- `apps/web` is Next.js 16.
- **The browser only talks to it.** Pages are Server Components that call the
  API on the server. Mutations are Server Actions; Next.js checks their
  Origin, which is our CSRF protection.
- **There is no generic proxy route.** Each call is a typed operation of the
  generated client. The destination is fixed by `NEXUS_API_URL`, never by the
  request. Redirects are refused, and every call has a 10 s deadline.
- **Cache Components are off,** and every page is `Cache-Control: no-store`.
  Every page is per user.

### Tokens
- **Both tokens live in `httpOnly`, `SameSite=Strict`, `Secure` cookies**
  (`nx_at`, `nx_rt`). Page JavaScript cannot read them.
- **Renewal happens in `proxy.ts`, before rendering,** because Server
  Components cannot set cookies.
  - A missing or expiring access token is refreshed, and the new cookies go
    both to the browser and to the current render.
  - A 401 from refresh ends the session (cookies cleared, to `/login`). Any
    other failure is transient and keeps the cookies.
- **Refresh is single-flight** (`RefreshCoordinator`). ADR-020 revokes the
  whole family when a rotated token is presented twice, and requires clients
  to refresh one at a time.
  - Every request carrying the same refresh token shares ONE API call.
  - The result stays shared for 10 s after it settles, for requests the
    browser sent before it received the new cookies. Without this, a page
    plus its prefetches, or two tabs, would log the user out.
  - Keys are SHA-256 hashes. The map is bounded, and swept at most once a
    second (ADR-035).
- **About the 10 s window:** this is not the API grace window that ADR-020
  rejected. The API still never accepts a rotated token. The BFF only avoids
  presenting one: it hands its own result to a request that holds the same
  cookie. A thief with that cookie also has the access cookie, which is
  equally valid.
- **Logout** revokes the refresh token at the API, then clears the cookies.

### Pages without a session (amended 2026-11-30)
- **`/login`, `/register`, `/verify-email`, `/forgot-password` and `/reset-password`,** as exact
  paths (`isPublicPage`). Any other page without a session goes to `/login`.
- **A password reset also clears this browser's cookies.** The API has already revoked the refresh
  tokens. Access tokens held elsewhere last up to 15 minutes (threat model R8).
- **Account links** carry their token in the fragment (ADR-019).

### The client address
- **The API sees every request coming from the BFF,** so its per-IP limits
  need the real client (ADR-056: `NEXUS_TRUSTED_PROXIES`).
- **Verified on 16.4.6:** `next start` passes a client-supplied
  `X-Forwarded-For` through UNTOUCHED, so the header cannot be trusted as
  Next.js hands it over.
- **`server.mjs` is a thin entry server** that REPLACES the header with the
  TCP peer before Next.js runs. `NEXUS_WEB_BEHIND_PROXY=true` uses the
  rightmost entry instead, which is what a reverse proxy in front appended.
  This app must then be reachable only through that proxy.
- **The BFF forwards exactly one IP literal.**

### 409
- **Edits send only the changed fields,** conditioned on the version the page
  was rendered with.
- **On `version_conflict` the action reloads the issue** and returns both
  versions. The form re-renders on the NEW version with the user's changes
  filled in, names the fields both people changed, and offers "save on top of
  the new version" or "discard".
- **It is never retried silently,** which would overwrite the other person's
  change unseen.
- **Other 409 codes get their own messages:** `invalid_transition`,
  `project_archived`. The client keys on codes, never on prose (ADR-010).

### Generated client (11.2, pulled in)
- **`openapi-typescript` generates `src/api/schema.ts`** from
  `docs/api/openapi.json`, and `openapi-fetch` calls it typed.
- **CI fails when it is stale** (`npm run check:api`), the same contract
  discipline as ADR-051.

## Consequences
- **Running it** needs the API with `NEXUS_FORWARD_HEADERS=native` and
  `NEXUS_TRUSTED_PROXIES` set to the BFF's address (see `apps/web/README.md`).
- **One web instance, or sticky sessions per user,** because single-flight is
  per process. Several instances would need a shared lock (Redis), which is a
  later decision.
- **Verified locally:** an end-to-end browser run against a real API
  (`apps/web/e2e/smoke.mjs`) passes 24 of 24 checks. They cover:
  - httpOnly cookies;
  - escaping of user text;
  - the full 409 flow between two users;
  - five concurrent pages with an expired token: one refresh, and the session
    survives;
  - logout revocation;
  - a forged `X-Forwarded-For` failing to escape the login limit.
- **Mutation:** with single-flight disabled, the e2e run fails exactly as
  ADR-020 predicts. The API logs the reuse, revokes the family and the user is
  logged out. Three unit tests fail as well.
- **Not yet:**
  - the e2e run in CI (it needs the API and its database up);
  - a Docker image for the web app;
  - realtime (11.3).

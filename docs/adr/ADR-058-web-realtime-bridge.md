# ADR-058 - Realtime in the web client: an SSE bridge, the token stays on the server

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 11.3: realtime updates in the web client. The API's gateway
(ADR-031) has three properties that matter here:
- it is STOMP over WebSocket, authenticated by `Authorization: Bearer` in the
  CONNECT frame;
- it re-checks access on every message;
- it stops delivering after the access token's `exp`, so a client must
  reconnect with a fresh token.

The web client never gives tokens to the browser (ADR-057). A browser STOMP
client would need the token in JavaScript.

## Decision
- **Server-Sent Events bridge.**
  - The browser opens `EventSource('/events/projects/{id}')`: same origin,
    authenticated by the session cookies, read-only.
  - A route handler opens ONE upstream STOMP session per stream with the
    caller's access token in CONNECT, and subscribes to
    `/topic/projects/{id}`.
  - The API decides access, at SUBSCRIBE and on every message.
- **Only ids reach the browser.** Every upstream body is rebuilt from a
  closed set of fields, each validated: `eventId`, `type`, `issueId`,
  `projectId`, `occurredAt`.
  - An event for another project is dropped.
  - Frames are JSON, so they cannot inject SSE lines.
  - STOMP debug logging is off, because frames carry the token.
- **Lifecycle.**
  - The stream ends 5 s before the access token expires.
  - The browser's EventSource reconnects by itself (`retry: 2000`), through
    `proxy.ts`, which renews the session (single-flight, ADR-057).
  - A refused CONNECT or SUBSCRIBE sends an `end` event, and the client stops
    for good instead of reconnecting in a loop.
  - There is a heartbeat comment every 25 s, and a 10 s deadline to connect
    upstream.
- **Bounds:** at most 5 streams per browser and 1000 per process; beyond
  that, 503 with `Retry-After`.
  - 5, not 6: Chrome allows 6 HTTP/1.1 connections per host, so one must stay
    free for pages and Server Actions.
  - **Amended 2026-11-26.** The key is the `nx_sid` cookie, a random id that
    is set at login and never rotates, kept across refreshes and deleted at
    logout. It used to be a hash of the refresh token. That token ROTATES, so
    every refresh granted a new budget of 5. One live tab opened before a
    refresh plus five opened after it held all 6 connections, and no other
    page of the site loaded. The 12.2 e2e run found this. It is guarded by
    `streamKey` unit tests and the e2e check "a refresh does not grant another
    stream budget".
  - `nx_sid` is not a credential. Forging it only changes the forger's own
    budget. The JWT `sub` was rejected as a key: the BFF does not verify
    tokens, so a forged `sub` could consume a colleague's budget.
- **UX.**
  - On the project page, an event triggers `router.refresh()`. Events are
    deduplicated by `eventId` (delivery is at least once) and debounced, so a
    burst produces one refresh.
  - On the issue page, a change by someone else is ANNOUNCED with a "Reload"
    button, never applied by itself: re-rendering would reset the editor and
    lose what the user is typing. Saving anyway still goes through the 409
    flow.
- **Rejected:**
  - **A WebSocket proxy in `server.mjs` that rewrites the CONNECT frame.** It
    would be more code on a raw protocol, and it would give the browser a
    socket that reaches the API.
  - **Polling.** It adds load for nothing.

## Consequences
- **Per process, like single-flight.** Each stream holds one upstream socket
  for as long as it lives.
- **The API's single-instance limit applies** (ADR-031/032: more than one
  process needs `nexus.realtime.fanout=redis`).
- **Verified end to end** (`apps/web/e2e/smoke.mjs`, 31/31 against a real API
  with 1-minute tokens):
  - another user's new issue appears without a page reload;
  - the issue page announces a change and keeps the user's typing;
  - a user of another organization is refused and receives nothing;
  - **updates keep arriving after the access token expired** (the stream
    reconnects).
- **Mutation:** with the close-before-expiry removed, the run fails on
  exactly that check. After `exp` the API delivers nothing more, as ADR-031
  says.
- **Unit tests:** sanitising, frame encoding, the close deadline, the limiter
  and deduplication.
- **Not yet:** notifications (`/user/queue/notifications`) are not shown in
  the UI.

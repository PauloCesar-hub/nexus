# ADR-070 - Notifications in the web client: a background count that never renews the session

**Status:** Accepted
**Date:** 2026-11-30

## Context

The API has had an inbox since ADR-029. It checks the caller's current access on every read, so
losing access to a project hides its notifications and lowers the count. The web client needs a
count in the header of every page. That makes it ask in the BACKGROUND, without the person doing
anything, which raises two problems:
- `proxy.ts` renews an expiring session on every request. A forgotten tab would keep someone
  signed in until the session's absolute limit (30 days after login, ADR-020), with its refresh
  token rotating all the time. Without those requests, the session ends after 14 days unused.
- Next.js runs Server Actions one at a time. A count in one could hold up a save.

## Decision

- **`GET /notifications/count` is a Route Handler** that makes one fixed, read-only API call and
  returns `{unread}` only. It is not a generic proxy (ADR-057).
- **It never renews the session.** The `proxy.ts` matcher skips this exact path, and the handler
  never writes a cookie. With a missing or expired access token it answers 401, and the bell keeps
  its last number. Opening a page renews the session as usual.
  **A new background request must follow the same rule.**
- **`GET /issues/{id}/comments` is the second background read** (added on 2026-12-01), with the same
  rules. Realtime messages can be missed, so the open issue page reads its loaded comments again: every
  5 seconds for each loaded page, only while the tab is visible. It was first a Server Action, and it
  renewed the session of a forgotten tab. "Show more comments" is still one, because the person asks
  for it. A new comment that belongs to a page not loaded yet stays on screen (`reconcile`).
- **The bell asks:** when the page changes, when the tab becomes visible, after something is marked
  as read, and once a minute while the tab is visible. Hidden tabs ask nothing.
- **It polls instead of using a live stream.** The API can push to `/user/queue/notifications`
  (ADR-031), but a browser gets only a few streams (ADR-058), and the project and issue pages need
  them. A count up to a minute old is good enough.
- **Titles are read with the caller's own access.** Notifications carry ids only, so the page reads
  each issue. One that cannot be read (for example, in the trash) shows no title.
- **Opening a notification is a Server Action** that marks it as read and redirects to
  `/issues/{id}`. Both ids must be UUIDs, so it cannot redirect anywhere else. If marking it
  fails, the issue still opens.

## Consequences
- **More API reads:** about one small count per minute for each visible tab, and up to 15 issue
  reads for each page of notifications (`PAGE_SIZE`). The load has not been measured. If it
  matters, the API can return the titles with the list, with the same access check.
- **After about 15 minutes without opening a page, the count stops updating** until the person
  opens one. That is the price of not renewing the session. The live streams of the project and
  issue pages are different: they still reconnect through `proxy.ts` (ADR-058) and renew it.
- **"Mark all as read" also marks** notifications that arrived after the page was opened, and those
  on other pages.
- **A notification does not say who made the change,** although the API returns that person's id.
- **A notification opens from a button, not a link,** so it cannot be opened in a new tab.

## Verification
On 2026-11-30, locally (macOS arm64, Node 26, Chrome), on throwaway containers:
- 119 unit tests, types, lint and the production build passed;
- `apps/web/e2e/smoke.mjs` passed 97 of 97 checks. These include: the person who made the change is
  not notified, losing access to a project hides its notifications and lowers the count, and with
  an expired token the count answers 401, sets no cookie and keeps the refresh token;
- **Mutation:** letting `proxy.ts` handle the count path failed one unit test and two browser
  checks. The count then answered 200 with a renewed session;
- the page did not scroll sideways at 1280, 390 and 360 px.

**Not tested:** the one-minute timer itself (the browser test triggers the visibility event), an
issue that cannot be read, load, other browsers and a screen reader.

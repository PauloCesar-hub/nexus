# ADR-073 - The web client covers the rest of the API: changes act on the current state

**Status:** Accepted
**Date:** 2026-11-30

## Context

The owner asked for the functions the web client was missing. It used 37 of the API's operations.
54 were missing. Three of those need no page: `/auth/refresh` (`proxy.ts` already calls it), the
Alertmanager webhook, and sending metric samples (machines do that).

## Decision

### New things and changes use different requests
- **Creating something sends an `Idempotency-Key`** (`sendDraft`, `DraftForm`). A retry after a lost
  answer cannot create it twice. Once the API CONFIRMS the creation, the form is cleared and gets
  a new key. Before, a second identical note was replayed: it looked saved and was not.
- **Changing something never sends one** (`change`, `ActionButton`, `ChangeForm`). With a key, the
  same choice made twice would replay the old answer, and the page would show success even if
  someone had changed it in between. A change is protected by its version, where the API has one.
- **A change that is hard to undo asks first.**

### The API decides
- **The pages do not copy permissions or workflows.** Most controls are shown to everyone, and the
  API's refusal is explained. The issue page hides its trash button, and the moderation of other
  people's comments, from known MEMBERs. That only affects what is shown. Incidents offer exactly
  the API's `allowedTransitions`.
- **Each automation trigger has its own form,** because each one has its own fields (ADR-042).
- **A password change or a deactivation clears this browser's session** after the API accepts it.

### The assistant has its own route
- **`POST /projects/{id}/assistant/ask` is a Route Handler, not a Server Action.** Server Actions run
  one at a time, and a model can take minutes, so signing out would wait behind it. Only
  this call has a longer deadline (180 s instead of 10 s).
- **It does not get a Server Action's Origin check, so it has its own:** the `Origin` host must be
  the request's `Host`, and only JSON is accepted. The cookies are also `SameSite=Strict`. A
  reverse proxy must keep the public `Host`.
- **The body is read up to 16 kB and no further.** Checking the size after reading it all would
  already have used the memory.
- **Answers are plain text** (ADR-055): never HTML or links, and nothing in them is loaded.

### A running deployment refreshes its page for at most a minute
It refreshes every 2 s, up to 30 times, and only while the tab is visible. These refreshes go
through `proxy.ts`, which can renew the session, so they are bounded (ADR-070). The page has no form
that a refresh could reset.

## Consequences
- **Names, the team picker and whether someone is a known MEMBER come from the first 100 members**
  of the organization.
- **Metric samples can be sent only through the API.**
- **There is still no page for** active sessions (the API has none).
- **Most pages read the API several times.** The load has not been measured.

## Verification
On 2026-11-30, locally (macOS arm64, Node 26, Chrome), on throwaway containers:
- **159 unit tests,** types, lint and the production build passed;
- **`apps/web/e2e/smoke.mjs` passed 149 of 149 checks.** Among them:
  - the same role change made twice really runs both times, even after someone else undid it;
  - the same incident note can be added twice on purpose;
  - stale versions are refused for issues, environments and incidents;
  - the last owner cannot leave, and a plain member cannot archive a project, see its trash or the
    audit log, or deploy to production;
  - a password change ends every session, and a deactivated account cannot sign in;
  - a failed deployment opens an incident through one automation, and another adds its note;
  - 16 project and organization pages are 404 for a person from another organization;
  - an assistant answer with HTML, a script, an image and a link is shown as text, and loads nothing
    (the answer was simulated in the browser);
  - questions are refused from another origin, without one, not as JSON, or too big;
  - the audit log of the test organization (100 entries, the same number as in the database) holds
    no e-mail.
- **Screenshots of most new pages,** at 1280 px and 360 px. Some pages were checked at only one of
  those widths. They showed two mobile layout problems that the sideways-scroll check cannot see,
  and both were fixed.

**Not tested:** the assistant with a real model through the web client, the one-minute refresh
limit, load, other browsers, a screen reader, CI, kind and the Docker image.

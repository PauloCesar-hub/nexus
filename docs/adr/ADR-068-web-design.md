# ADR-068 - The web client gets a real design, still in React, with no UI library

**Status:** Accepted
**Date:** 2026-11-30

## Context

Phase 11 kept the web client deliberately plain. To use Nexus on their own machine, the owner asked
for a good-looking client similar to GitHub, which ends that rule. They mentioned both React and
Angular. After seeing what each would cost, they chose React with TypeScript and text in English.

## Decision

- **Keep Next.js and the BFF (ADR-057).** Angular would have meant rebuilding the token handling,
  the single-flight refresh and the realtime bridge for the same look.
- **GitHub's layout ideas, Nexus's own identity:** its own name, logo, icons and colours. Nothing is
  copied from GitHub.
- **Plain CSS and our own SVG icons.** There is no UI library, external font or CDN: no new
  dependency to scan, and the pages load nothing from other servers. Colours are CSS variables.
- **The light/dark choice is made in the browser,** in a readable cookie (`nx_theme`) that holds
  only that preference. It is not a Server Action: setting a cookie in one renders the page again,
  which could reset an open editor. Without a choice, the page follows the system.
- **Inline styles never take free text from users.** A label colour must match `#RRGGBB` exactly
  (`safeColor`). Other user text is rendered as plain text (ADR-016).
- **The workflow stays in the API (ADR-015).** The page offers every status, and shows an error if
  the API refuses the change.

### The issue page must not lose unsaved changes
- **Comments are separate from the editor.** Adding one does not render the page again. A live
  comment event only makes the comments read again.
- **The editor starts again only for a new version.** Only a save or the Reload button brings one
  in. This also removes the conflict banner after a successful save.
- **Live events do not say who made a change** (ids only, ADR-058). Before announcing one, the page
  reads the issue and compares its version and labels with what it shows (`isOutdated`), so it does
  not announce the caller's own save. If that read fails, it announces the change.
- **There is one live stream per page,** because a browser gets only a few.

## Consequences
- **More API reads:**
  - each issue page: 1 read before, 6 now (issue, project, comments, caller, organization, members);
  - each project page: 4 reads, up from 2;
  - each live change to an open issue: one more read per person viewing it.

  All of them check the caller's access and count against the rate limits. The effect under load
  has not been measured.
- **Names come from the first 100 members** of the organization. Other people appear as "Someone",
  or without a name in the issue list.
- **With more than 100 comments, live updates are limited.** Until all of them have been loaded, new
  ones do not appear by themselves. After that, new comments past the first 100 still need a page
  reload. Comments that someone else deleted also stay until then.
- **Without live updates, the Reload button does not refresh the comments.** Reloading the page
  in the browser does.
- **Not in the web client yet:** changing the assignee or labels, editing or deleting comments,
  notifications, deployments, incidents, and a dashboard.

## Verification
On 2026-11-30, locally (macOS arm64, Node 26, Chrome), on throwaway containers:
- 92 unit tests, types, lint and the production build passed;
- `apps/web/e2e/smoke.mjs` passed 65 of 65 checks. These include: a comment reaches both people
  without losing an unsaved edit, the caller's own save is not announced, the conflict banner goes
  away after a save, the filters and tabs work, a status change that the API refuses shows an error,
  and the theme survives a reload;
- nine pages were opened at 1280 px (light and dark) and 390 px (dark), plus the edit view. None
  scrolled sideways, and the only console error was the expected 404. Some of the screenshots were
  reviewed by eye.

**Not done:** an accessibility audit (screen reader, measured contrast), other browsers, CI, kind
and the Docker image.

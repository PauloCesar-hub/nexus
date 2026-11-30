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
  comment event only makes the comments read again. Labels work the same way: they have no
  version (ADR-016), so each click is saved at once.
- **Editing a comment uses the version the edit STARTED from,** never one that a live update
  brought in. Otherwise a save could overwrite a change the author had not seen. On a conflict the
  page shows the current text, and only then can the author replace it. One comment is edited at a
  time. If it is deleted elsewhere meanwhile, the author's text stays on screen.
- **One save can be three API writes** (text and priority, then assignee, then status), each
  conditioned on the version the previous one produced. If a later write is refused, the form
  continues from what was saved and keeps only the rest. Before, the next save conflicted with the
  caller's own change.
- **The editor starts again only for a new version.** Only a save or the Reload button brings one
  in. This also removes the conflict banner after a successful save.
- **Live events do not say who made a change** (ids only, ADR-058). Before announcing one, the page
  reads the issue and compares its version with the one it shows (`isOutdated`), so it does
  not announce the caller's own save. If that read fails, it announces the change.
- **There is one live stream per page,** because a browser gets only a few.

## Consequences
- **More API reads:**
  - each issue page: 1 read before, 7 now (issue, project, comments, caller, labels, organization, members);
  - each project page: 4 reads, up from 2;
  - each live change to an open issue: one more read per person viewing it.

  All of them check the caller's access and count against the rate limits. The effect under load
  has not been measured.
- **Names come from the first 100 members** of the organization. Other people appear as "Someone",
  or without a name in the issue list. Only those 100, plus the current assignee, can be chosen as
  assignee. Some of them may not see a private project: the API then refuses (`invalid_assignee`).
- **With more than 100 comments, live updates are limited.** Until all of them have been loaded, new
  ones do not appear by themselves. After that, new comments past the first 100 still need a page
  reload. Comments that someone else deleted also stay until then.
- **Without live updates, the Reload button does not refresh the comments.** Reloading the page
  in the browser does.
- **Labels changed elsewhere:** one created after the page was opened appears as "New label" until
  a page reload.
- **Not in the web client yet:** renaming or deleting a project's labels, deleting other people's
  comments (project managers can through the API), and pages for
  deployments and incidents. The dashboard (ADR-069) lists the newest ones. Notifications came
  with ADR-070.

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

Later the same day, for assignees, labels and comment editing, with the same setup: 103 unit tests
and 77 of 77 browser checks passed. The browser checks include:
- the same comment edited in two windows, after a live update reached the first one. A mutant that
  saved with the live version failed this check;
- a comment deleted while its author was editing it elsewhere;
- a label change during an unsaved issue edit;
- a partly refused save, corrected without a conflict.

They also found that a label box did not change until the API answered. It now changes at once, and
goes back if the API refuses. That undo has no browser check.

**Not done:** an accessibility audit (screen reader, measured contrast), other browsers, CI, kind
and the Docker image.

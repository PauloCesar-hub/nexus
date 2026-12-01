# ADR-074 - Moving projects between platforms: files, not connections

**Status:** Accepted
**Date:** 2026-12-01

## Context

The owner asked for GitHub repositories with their SSH, HTTPS and GitHub CLI commands, and for a way
to bring in projects from other platforms.

## Decision

### Nexus links to a repository and does not host it
- **`PUT /projects/{id}/repository`** (project managers) stores one address, always as
  `https://host/owner/name`. The SSH forms are accepted and converted. The Code button builds its
  commands from that address.
- **People paste those commands into a terminal, so `RepositoryUrl` is an allowlist.** It refuses
  every character a shell gives a meaning to, every part that starts with `-` (git and ssh would read
  it as an option), credentials, ports, queries and non-ASCII names. The web client checks the
  address again before it shows a command. **Never relax one check without the other.**
- **Nexus never opens the address,** so it cannot be used to reach internal services (SSRF).

### Issues come from files
- **Nexus stores no token of another platform and calls none of their APIs.** Direct connections
  would need credential storage and protection against SSRF, so they need their own ADR.
- **The browser reads the file** (`src/lib/importer.ts`) and turns it into ONE format. Only the
  issues are sent to Nexus, not the file. The API knows nothing about the other platforms' formats.
- **Accepted files:** `gh issue list --json`, GitLab (issues API JSON, or CSV), any CSV with a header
  row, and a Nexus export. The format is recognized from the content, not the file name. The limits
  are 20 MB and 5,000 issues per file.
- **Nothing is changed silently.** The preview reports issues left out, shortened text, labels left
  out, and statuses, priorities and dates it could not read. A date that can be read two ways
  (03/04/2024) is not guessed. A file that is not UTF-8, or UTF-16 with a byte order mark, is refused.

### `POST /projects/{id}/issue-imports`
- **Project managers only.** Up to 100 issues per call, all or nothing.
- **`dryRun` is required.** A preview that forgot it must not become a real import. It runs the
  same checks and writes nothing.
- **Sending a batch again creates nothing new.** `issue_import_refs` (V36) holds one row per
  (project, source, external id). It is read and written under the project row lock, so two imports
  at once cannot copy an issue. There is no `Idempotency-Key`: after a failure, the person imports
  again, and the issues already imported are skipped.
- **The row stays when the issue goes to the trash,** so importing again does not bring it back.
- **A CSV needs a column with a stable ID,** and a name for where it comes from (`jira:WEB-1`).
  Otherwise, ids from two tools could clash and the second file's issues would be skipped. GitLab
  uses `/-/issues/1` and `/-/work_items/1` for the same issue, so both become the first form.
- **An export brought back into its own project creates nothing.** With the source `NEXUS`, the ids
  are also compared with the issues of THIS project only. Another project's id is treated like an
  unknown one.
- **The first status is not a transition,** so `IssueStatusTransitions` does not apply. The original
  creation date is kept, between 1970 and now. The audit record has the real import time.
- **Nobody is matched to an account.** The person who imports becomes the creator, and there is no
  assignee. Matching people by name or e-mail could give someone else's work to the wrong person.
- **`IssueImported`, not `IssueCreated`.** `IssueCreated` would notify every project member once per
  issue. `IssueImported` is audited (id and source only) and feeds the assistant's search. It sends
  no notifications and no realtime messages, so other open pages need a reload. It covers the
  issue's labels too. Each new label still publishes `LabelCreated`.
- **An import can leave a project with at most 200 labels** (409 `label_limit_reached`), because the
  list of labels has no pages (ADR-016). Labels created by hand have no limit.
- **OpenAPI names a schema after the simple class name.** Two nested records called `Item` became
  one schema, and the contract lost the response's fields. Request and response types need
  different names.

### Export
- **`GET /projects/{id}/export` in the web client** uses the existing issue list with the caller's
  access. It leaves out the trash, comments and people.
- **It is streamed.** If a page fails midway, the download fails and what arrived is not valid JSON.
  A partial file can never pass for a complete one. It is not a snapshot: changes made during the
  export may be included or missed.

## Consequences
- **Comments, attachments, authors, assignees, milestones and links between issues are not moved.**
  Importing again does not update issues already imported.
- **A Trello JSON export is not supported,** only CSV.
- **The export is JSON for Nexus.** Other platforms would need it converted.
- **The external id may contain an address or a key of another platform.** It is tenant data, and it
  is never logged, audited or put in an event.
- **If a CSV is imported under another name, or its IDs change,** its issues are imported again as
  copies. So is an issue that moves to another repository, because its address changes.
- **Going A -> B -> A copies the issues in A.** In B they have new ids, and the export does not keep
  the original ones.
- **Only hosts on the default ports can be linked.** The commands assume the usual `git@` SSH user.

## Verification
On 2026-12-01, locally (macOS arm64, JDK 25, Node 26, Chrome), on throwaway containers:
- **`./mvnw clean verify`:** 1302 tests, 0 failures, 4 skipped.
- **Mutation tests:** 13 of 13 were caught. Among them: no manager check, no project lock, ids looked up in every
  project, a dry run that takes a number, and an import that notifies people.
- **Web:** 233 unit tests, types, lint and the production build passed. `apps/web/e2e/smoke.mjs`
  passed 170 of 170 checks. In one of them, the connection fails after 100 of 150 issues, and importing
  again finishes without copies. In another, an export imported into a second project gives the same
  titles, descriptions, statuses, priorities, dates (to the millisecond) and labels.
- **Real files:** a small public GitHub list (5 issues, `gh`) and a public GitLab API answer (3 issues)
  were read without any notes. They were not imported, and they are not in the repository.
- **Screenshots** at 1280 px and 360 px. They showed that the Code panel went past the edge of a
  360 px screen. It was fixed, and the browser test now checks it.

**Not tested:**
- files really exported by Jira, Trello or Linear, or GitLab's CSV (the tests use hand-made
  files with the column names we expect);
- running the clone commands;
- a 5,000-issue import, and the time an import holds the project lock;
- other browsers, a screen reader and CI.

**Later the same day,** both Docker images (arm64) passed `kind-e2e.sh`. Its browser test includes
the import, the export and the Code button, through the ingress and with 2 replicas each of the api
and the web client.

# Contributing to Nexus

Nexus is a solo/small-team learning-through-production project, but it is
run with the discipline of a real engineering org. That's the point.

## Branching model

```
main        always deployable
develop     integration branch
feature/*   new functionality
fix/*       bug fixes
```

- `feature/*` and `fix/*` branch off `develop`.
- `develop` merges into `main` only through a reviewed PR that has passed CI.
- No direct commits to `main` or `develop` (branch protection enforces this).

## Commit messages — Conventional Commits

```
<type>(<scope>): <short summary>

<optional body>

<optional footer>
```

Types: `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `build`,
`ci`, `chore`, `revert`.

Examples:

```
feat(identity): add refresh token rotation
fix(issue): prevent lost update on concurrent status change
docs(adr): record ADR-002 outbox pattern decision
ci: add security scan stage to pipeline
```

Breaking changes: add `!` after the type/scope (`feat(identity)!: ...`) and
explain the break in the body under a `BREAKING CHANGE:` footer.

## Pull requests

Every PR must pass, in order:

```
Compile → Lint → Unit tests → Integration tests → Security scan → Build
```

A PR is not mergeable unless it can honestly check the boxes in
[`docs/architecture/definition-of-done.md`](docs/architecture/definition-of-done.md)
for the piece of work it contains — code, tests, docs, logging, metrics,
tracing, security, error handling, migration, and performance consideration
where relevant.

The PR **title** must be a Conventional Commit (checked by the `pr-title`
workflow) because it becomes the commit message.

## Merge strategy

| PR                                  | Merge with       | Why                                                        |
|-------------------------------------|------------------|------------------------------------------------------------|
| `feature/*`, `fix/*`, ... -> `develop` | **Squash**       | One conventional commit per change on `develop`.           |
| `develop` -> `main` (release)       | **Merge commit** | Keeps `main` and `develop` on the same history.            |

Never squash `develop` into `main`: the squash commit exists only on `main`,
the histories diverge, and every following release PR conflicts. `main`
does not require "up to date with base" for the same reason; required
checks still run on the PR's merge result.

```bash
gh pr merge <n> --squash --delete-branch   # feature -> develop
gh pr merge <n> --merge                    # develop -> main (never delete develop)
```

## Architecture Decision Records (ADRs)

Any decision with real long-term weight (a new dependency, a pattern change,
a data model shape, a security tradeoff) gets an ADR in `docs/adr/`, numbered
sequentially (`ADR-001-...`, `ADR-002-...`). Use
[`docs/adr/ADR-001-modular-monolith.md`](docs/adr/ADR-001-modular-monolith.md)
as the template for structure.

## Engineering notebook

`docs/learning/` is not documentation for a recruiter. It's the record of
what was actually learned while building each piece — the outbox pattern,
idempotency, Kubernetes, observability, distributed systems tradeoffs. Write
in it as topics get implemented, not retroactively.

- License: [Proprietary — all rights reserved](LICENSE).
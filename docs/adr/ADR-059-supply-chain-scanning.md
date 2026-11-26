# ADR-059 - Supply-chain scanning: secrets in history, images, pinned tools, Dependabot

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 12.5. What CI already had:
- OWASP dependency-check on the API's Maven dependencies, gating at
  CVSS >= 7;
- `npm audit` on the web app.

What it did not have:
- **No image scanning.** The Docker image was built only on `main` and never
  scanned. Its OS packages and JRE are what actually ship.
- **No secret scanning.** The repository is private, so GitHub's native secret
  scanning would need paid Advanced Security.
- **No automated updates.** A fixed CVE stays until someone notices.

## Decision
- **Secret scan, a new CI job.** gitleaks runs over the **whole git history**
  (`fetch-depth: 0`). A secret deleted in a later commit is still in every
  clone.
  - **First run: 5 findings, all reviewed.** Two are a truncated example JWT
    in the README. Three are the `REAL_SECRET` test fixture in
    `JwtSecretGuardTest`; searching the whole history found it only in that
    file.
  - **Exceptions are per finding.** They live in `.gitleaksignore` as exact
    fingerprints (commit:file:rule:line). We never allowlist a path or a rule,
    so a new secret in the same file is still caught. This was verified: a
    planted AWS key in that file, and a GitHub token in a new file, were both
    found.
- **Image scan in the Build job, on EVERY run** (not only `main`).
  - **Trivy scans the built image:** the OS packages and the jar's libraries.
  - **Gating:** fixable HIGH/CRITICAL (`--ignore-unfixed`). A finding with no
    fix cannot be acted on by a bump; it is reported, not blocking.
  - **Report:** a full JSON report of all severities is uploaded as an
    artifact.
  - **Dockerfile:** `trivy config` gates HIGH/CRITICAL misconfigurations.
  - **Verified:** our image passes with 0 fixable HIGH/CRITICAL, and
    `alpine:3.12.0` fails the same gate (36 fixable HIGH/CRITICAL).
- **Pin what runs.**
  - **The scanners run as containers pinned by digest.** We do not use
    third-party actions: a re-pointed tag of a security tool is itself a
    supply-chain attack.
  - **The Dockerfile's base images are pinned by digest.**
- **Dependabot** (`.github/dependabot.yml`):
  - **Ecosystems:** Maven, npm, Docker base images and GitHub Actions.
  - **When and where:** weekly, onto `develop`.
  - **Grouping:** minor and patch updates are grouped per ecosystem; majors
    come alone.
  - **Titles:** `build(deps): ...` / `ci(deps): ...`, which pass the
    Conventional PR title check.

## Consequences
- **Two trade-offs we accept:**
  - The Build job also builds and scans the image on every PR: a few minutes
    more.
  - The Trivy database is cached (`restore`/`save`, like the NVD database),
    with two mirrors (GHCR and ECR) against registry rate limits.
- **Accepted LOW finding:** the Dockerfile has no `HEALTHCHECK` (DS-0026).
  Health is the Actuator probes' job (ROADMAP 12.3).
- **Pinned scanner digests are not updated by Dependabot.** They live inside
  `run:` lines. Bump them by hand, re-verifying the digest from the
  publisher.
- **Not done here (repository settings, the owner's call):**
  - turning on Dependabot alerts and security updates;
  - GitHub secret scanning, which needs Advanced Security on a private
    repository.

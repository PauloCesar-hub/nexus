# ADR-003 - Upgrade Spring Boot 3.3.5 -> 3.5.16 (not 4.x yet)

**Status:** Superseded by ADR-011 (Spring Boot 4.2, 2026-11-23)
**Date:** 2026-11-23

## Context

The Sprint 0 pom pinned Spring Boot `3.3.5` and required any bump to go
through its own PR + ADR. On the first real build (ROADMAP Phase 0) the
state of the release lines was:

- `3.3.x`: out of open-source support - no more security patches.
- `3.5.16`: latest patch of the last 3.x line.
- `4.2.0`: latest overall. 4.x moves to Spring Framework 7, Jakarta EE 11,
  Hibernate 7, Jackson 3, and removes APIs deprecated in 3.x.

Running a security-focused platform on an unpatched framework line is not
acceptable, and the OWASP scan added in ROADMAP 0.4 (gating at CVSS >= 7)
would keep CI red on it.

## Decision

Upgrade to **3.5.16** now. Treat 4.x as a separate, later migration with
its own ADR.

Also drop the explicit `testcontainers-bom` import: Boot 3.5.16 manages
Testcontainers `1.21.4` itself (the version Phase 0 had to pin manually to
work with Docker Engine 29). One less version to keep in sync.

## Why not 4.x directly

- Two things change at once otherwise: the framework major AND a codebase
  that had never been compiled until today. If something breaks, we would
  not know which one caused it.
- 4.x is a real migration (Jackson 3 package rename, Hibernate 7 behaviour
  changes, removed deprecations), not a version-number edit. It deserves a
  focused PR with its own test evidence.
- 3.5 -> 4.x is the officially documented path; being on the latest 3.x
  first, with zero deprecation warnings, makes that step smaller.

## Verification (what was actually run)

- `./mvnw clean checkstyle:check verify`: 85/85 tests green (58 unit,
  27 integration on Testcontainers Postgres 16), no deprecation warnings.
- `./mvnw spring-boot:run`: boots, `/actuator/health` UP, register 201,
  no ERROR lines, no OTLP export errors.

## Consequences

- Back on a line with security patches; 3.5 OSS support is itself finite,
  so the 4.x migration must be planned (add to ROADMAP), not deferred
  indefinitely.
- Managed versions moved (e.g. Hibernate 6.6, Flyway 11, PostgreSQL driver
  42.7.11). Nothing in our code needed changes.

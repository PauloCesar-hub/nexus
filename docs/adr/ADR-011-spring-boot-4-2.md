# ADR-011 - Migrate to Spring Boot 4.2

**Status:** Accepted (supersedes the version choice in ADR-003)
**Date:** 2026-11-23

## Context

ADR-003 moved us to Boot 3.5.16 and deferred 4.x. ADR-004 then suppressed
Spring Framework 6.2.19 / Security 6.5.11 CVEs that have no OSS fix, with an
expiry of 2027-02-28 that would turn CI red by design (ROADMAP 0.7). Phase 1
is done and the codebase is still small - the cheapest moment to migrate.

Candidates: 4.1.3 (more patches in) or 4.2.0 (latest minor, longest OSS
window). Chose **4.2.0**: the longer support window matters more here, and
the 304-test suite plus the CVE scan cover the risk of a `.0`.

## What changed (all found by building and running, not assumed)

| Area | Change |
|---|---|
| Versions | Framework 7.1, Security 7.2, Hibernate 7.4, Jackson 3.1, Tomcat 11, Testcontainers 2.0, Flyway 12 |
| Starters (Boot 4 is modular) | `starter-web` -> `starter-webmvc`; Flyway needs `starter-flyway`; tracing via `starter-opentelemetry`; tests need `starter-webmvc-test` |
| Jackson 3 | `com.fasterxml.jackson.databind.*` -> `tools.jackson.databind.*`; `asText()` -> `asString()`, `findValuesAsText` -> `findValuesAsString`. (Jackson 2 remains only as jjwt-jackson's runtime dependency.) |
| Test APIs | `@AutoConfigureMockMvc` -> `org.springframework.boot.webmvc.test.autoconfigure`; `PostgreSQLContainer` -> `org.testcontainers.postgresql` (non-generic) |
| Nullability | `org.springframework.lang.Nullable` deprecated -> JSpecify `org.jspecify.annotations.Nullable` |
| Removed | Boot-3 patch overrides (`tomcat.version`, `log4j2.version`, `postgresql.version`, `jackson-bom.version`) - kept, they would have forced Tomcat 10 / a Jackson 2 BOM into Boot 4 |
| CVE suppressions | all entries removed: none of the targeted versions remain (Spring 7, kotlin-stdlib 2.4.21, Netty gone) |
| **Runtime-only surprise** | the OpenTelemetry starter pushes **metrics** to `localhost:4318` every minute by default -> WARN every minute without a collector. `management.otlp.metrics.export.enabled=false` (env `NEXUS_OTLP_METRICS_EXPORT`). The traces endpoint property was renamed to `management.opentelemetry.tracing.export.otlp.endpoint`. |

## Pitfall hit during the migration

The first "compiles fine" was false: the IDE (Eclipse compiler in the VS Code
Java extension) had written newer `.class` files into `target/`, so Maven's
incremental build skipped compilation and tests later failed with "Unresolved
compilation problems". Every verification after that used `./mvnw clean ...`.

## Verification

- `./mvnw clean checkstyle:check verify` with `-Xlint` deprecation output:
  304/304, 0 deprecation warnings, 0 Checkstyle violations.
- App run: Boot 4.2.0 / Tomcat 11.0.27 / Hibernate 7.4.15; no WARN/ERROR at
  startup or during 75 s; trace/span ids still in every log line; 0 OTLP
  lines.
- Docker image (`docker` profile): refuses to start without
  `NEXUS_JWT_SECRET`; with it, health UP, register/login/me OK, runs as
  non-root, no WARN/ERROR.
- OWASP scan: runs in CI on this PR (results recorded in the PR).

## Consequences

- ADR-004's deadline is met; its suppression list is empty.
- Code must use Jackson 3 types (`tools.jackson.*`); a Jackson 2
  `ObjectMapper` bean no longer exists.

# ADR-006 - No runtime dependency without a code path (Redis removed until first use)

**Status:** Accepted
**Date:** 2026-11-23

## Context

`spring-boot-starter-data-redis` was in the pom since Sprint 0 because Redis
is part of the planned stack (cache, rate limiting, pub/sub - see README and
`docs/architecture/system-context.md`). No code used it. Effects found while
doing ROADMAP 1.1:

- Its auto-configured health indicator joined the root `/actuator/health`.
  With Redis unreachable (CI has none) the API reported **503 DOWN** - a
  load balancer checking that endpoint would pull every instance over a
  dependency the API never calls. (`liveness`/`readiness` groups were not
  affected.)
- It brought lettuce, Netty and reactor-core onto the classpath: Netty alone
  had 20+ CVEs in the first OWASP run and needed a version override
  (ADR-004).
- Its connection settings were never exercised by any test.

## Decision

1. Remove the Redis starter and its `spring.data.redis.*` configuration from
   the API until the first feature that needs Redis. Redis stays in
   `docker-compose.yml`, so the infrastructure is ready.
2. General rule: **a runtime dependency enters the pom together with the
   first code path that uses it, and with tests that exercise it.**
3. When Redis comes back, decide explicitly whether it belongs in
   `readiness` (can the instance serve traffic without it?) and keep it out
   of `liveness`. Integration tests then get a Redis Testcontainer instead of
   relying on whatever the developer has running locally.

## Verification

- `HealthIntegrationTest` points Redis at a dead port and asserts
  `/actuator/health` is 200 UP; it failed (503) before this change.
- Full suite with local Redis running and integration suite with Redis
  stopped: both green. App and Docker image report UP with Redis stopped.
- `dependency:tree`: no Netty or lettuce left; the `netty.version`
  override from ADR-004 is removed.

## Consequences

- Smaller attack surface and one fewer patch override to maintain.
- Whoever implements caching / refresh tokens (Phase 2) re-adds the starter
  and owns the health-group decision above.
- `HealthIntegrationTest` stays as the guard against unused infrastructure
  dragging health down again.

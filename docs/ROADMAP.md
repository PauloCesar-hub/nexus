# Nexus Roadmap - everything still to do

Order follows the project brief (Core -> Identity -> Organization -> Project
-> Issue -> Platform -> Notification -> Audit -> Realtime -> Operations ->
Deployment -> Incident -> Observability -> Intelligence -> AI), with a
verification and hardening phase in front because nothing written so far has
ever been compiled or run.

Legend: `[ ]` todo. Each item should end up satisfying the Definition of Done.

---

## Phase 0 - Make it build and run (do this first)

**Status 2026-11-23: all done (0.1-0.7).**

- [x] **0.1** *(done 2026-11-23: wrapper regenerated as 3.3.4 `only-script` -
      no `maven-wrapper.jar` needed; `./mvnw -v` -> Maven 3.9.9 / Java 21.)*
      `bash scripts/bootstrap.sh`, then `cd apps/api && ./mvnw -v`.
      The `mvnw` script was fetched from apache/maven-wrapper and
      `.mvn/wrapper/maven-wrapper.properties` was written by hand - verify
      they agree (distribution vs. wrapper URL); regenerate with
      `mvn wrapper:wrapper -Dmaven=3.9.9` if not. Commit
      `.mvn/wrapper/maven-wrapper.properties` (it was wrongly gitignored;
      fixed in `.gitignore`).
- [x] **0.2** *(done 2026-11-23: compiled first try; OTel/Flyway deps resolve;
      Lombok was unused and is removed. Spring Boot bumped 3.3.5 -> 3.5.16, see
      ADR-003. **Still TODO: migrate to 4.x** with its own ADR.)*
      `./mvnw -q compile`. Expect some fixes. Verify the pinned
      Spring Boot `3.3.5` is still a supported line (pom comment); check that
      `opentelemetry-exporter-otlp`, `micrometer-tracing-bridge-otel`,
      `flyway-database-postgresql` resolve under that BOM. Drop unused Lombok.
- [x] **0.3** *(done 2026-11-23: 85/85 green. NONE of the suspicions below
      materialised. Actual failures were: (a) Testcontainers 1.20.1 can't talk to
      Docker Engine 29 (API too old) -> bumped to 1.21.4; (b) base test class used
      `@Testcontainers/@Container`, which stops the container per class while
      Spring caches the context -> real static singleton now; (c) 4 unit tests
      verified `publishEvent(any())`, which binds to the `ApplicationEvent`
      overload (one `never()` check passed vacuously); (d) JWT tamper test was
      flaky (last base64url char has padding bits). The `Persistable` / extra
      SELECT-on-merge concern is still worth measuring - tests pass, but no one
      checked the SQL.)*
      `docker compose up -d` then `./mvnw verify` (needs Docker).
      Likely first failures, in order of suspicion:
  - **Assigned-UUID + primitive `@Version` + `save()`**: Spring Data decides
    "not new" (id is set), calls `merge`, which does an extra SELECT and can
    misbehave. Standard fix: make entities implement `Persistable<UUID>`
    (`isNew()` backed by a transient flag set in `create`/`register`/`join`
    and cleared on `@PostLoad`/`@PostPersist`), or use a `Long` version.
    Affects `User`, `Organization`, `OrganizationMember`, `Project`,
    `ProjectMember`, `Issue`.
  - `ddl-auto: validate` mismatches (column `key` on `projects`; enum as
    `varchar`; `timestamptz` <-> `Instant`).
  - `IssueJpaRepository` JPQL bulk update (`clearAutomatically`).
  - `@Order` interplay of the two `@RestControllerAdvice` layers.
- [x] **0.4** *(done 2026-11-23: Checkstyle (minimal bug-focused ruleset)
      and OWASP dependency-check 13.0.0 are both gating. First real scan found
      CVEs >= 7: fixed by patch overrides (Tomcat, Netty, Log4j, pgjdbc,
      Jackson); Spring Framework 6.2.19 / Security 6.5.11 have no OSS fix, so
      narrow, justified, expiring suppressions per ADR-004. NVD key pre-check
      and always-saved NVD cache in CI. Unit/integration split 58 + 27 = 85.
      `docker build` verified, image boots non-root.)*
      Fix CI to match reality: Checkstyle and OWASP
      dependency-check run via `|| echo warning` but are not configured in
      the pom (add plugins + a ruleset, then make them gating). Confirm the
      unit/integration split works now that the base test class carries
      `@Tag("integration")` (unit job `!integration`, integration job
      `integration`). `docker build` step needs the wrapper in the image.
- [x] **0.5** *(done 2026-11-23: private repo `PauloCesar-hub/nexus`; CI green
      on push and on PR; branch protection on `main`/`develop` (PR + 5 checks
      required, admins not enforced); Conventional Commits enforced via the
      `pr-title` workflow + squash-only merges (PR title = commit message);
      actions bumped off Node 20 (checkout v7, setup-java v6, cache v6,
      upload-artifact v7).)*
      First green CI run on a PR; enable branch protection on
      `main`/`develop` (Task 006/007 of Sprint 0 were only partly done:
      Conventional Commits is documented, not enforced - add commitlint or a
      PR-title check).
- [x] **0.6** *(done 2026-11-23: OTLP endpoint removed from both profiles -
      Boot only creates the exporter when it is set; 0 export errors on boot.
      Re-add with the collector in Phase 9.)*
      Local run noise: tracing sampling is 1.0 and OTLP points at
      `localhost:4318` with no collector (export errors on boot);
      `application-docker.yml` references an `otel-collector` host that is not
      in `docker-compose.yml`. Add the collector (Phase 9) or silence for now.

- [x] **0.7 Migrate to Spring Boot 4.x - DEADLINE 2027-02-28.** *(done 2026-11-23, ADR-011: Boot 4.2.0; all suppressions removed.)* The
      Spring Framework 6.2 / Security 6.5 CVE suppressions in
      `apps/api/config/dependency-check/suppressions.xml` expire that day and
      CI goes red by design (ADR-004). Own PR + ADR: Framework 7, Jakarta EE 11,
      Hibernate 7, Jackson 3 (package rename `com.fasterxml` -> `tools.jackson`).
      On completion drop the patch overrides in `pom.xml` that Boot then
      manages, and the suppressions that no longer match.

## Phase 1 - Fix known defects in what exists

**Status 2026-11-23: all items done (1.1-1.14).**

Found while reviewing the code; each is a real behaviour issue, not style.

- [x] **1.1 Deny-by-default authentication.** *(done 2026-11-23, ADR-005:
      allowlist in the filter + strict canonical-path check; route-inventory
      test covers every MVC route; real-Tomcat bypass test; actuator reduced
      to health. Spring Security deferred to Phase 3.)* Today any endpoint that
      forgets `CurrentPrincipalHolder.require()` is silently public. Either
      add an allowlist of public paths to `JwtAuthenticationFilter`
      (`/auth/register`, `/auth/login`, `/actuator/health/**`) that 401s
      everything else, or adopt Spring Security properly (also unlocks
      OAuth2/OIDC later, Phase 3). Write ADR-005 for the choice. Also review
      what `/actuator/*` exposes unauthenticated.
- [x] **1.2 Catch-all handler hides client errors.** *(done 2026-11-23:
      `FrameworkExceptionHandler` extends `ResponseEntityExceptionHandler`,
      ordered BEFORE module advices. Found while fixing: a bad UUID in the path
      returned 400 with the raw framework message (Java type names) because
      Spring matched the module's `IllegalArgumentException` handler on the
      exception's CAUSE. Duplicated validation handlers removed from the 4
      modules. 8 client-error cases tested incl. no-leak assertions.)*
- [x] **1.3 Duplicate races become 500.** *(done 2026-11-23: measured first -
      10 concurrent identical registrations gave 9x 500 + 1x 201. A try/catch in
      the service could not work: the INSERT runs at commit, after the method
      returns. Adapters now `saveAndFlush` and translate ONLY the specific
      `uq_*` constraint (SQLState 23505) into the pre-check's exception;
      FK/NOT NULL/other violations stay 500. Deterministic test (duplicate via
      repository) + real-Tomcat race test (10 threads, 30 rounds green).
      Hibernate's SqlExceptionHelper silenced: it logged 2 error lines per
      expected 409.)*
- [x] **1.4 Login timing side channel.** *(done 2026-11-23: measured unknown
      email 4.3 ms vs wrong password 80 ms (18x). Now every rejection path -
      malformed, unknown, INACTIVE, wrong password - does exactly one BCrypt
      comparison; the dummy hash is generated at startup through the
      `PasswordHasher` port so it follows the configured cost. After: ratio
      0.98-1.01 over 4 runs. `LoginServiceTest` pins "one comparison per path";
      `LoginTimingIntegrationTest` measures medians. Note: register still
      reveals existing emails via 409 (accepted tradeoff) - this is defence in
      depth until registration gets rate limiting / email-based confirmation.)*
- [x] **1.5 Password length is checked in characters, BCrypt limits bytes
      (72).** *(done 2026-11-23, ADR-007. Worse than described: login with a
      72-byte password + ANY suffix returned 200 (BCrypt truncation); NFC vs
      NFD accents locked users out across devices. `PlainPassword` value
      object: NFC at register and login, 72-byte limit, no emoji (owner
      decision), no invisible/control chars, no leading/trailing space; login
      rejects > 72 bytes with timing kept uniform.)*
- [x] **1.6 `IllegalArgumentException` -> 400 is too broad.** *(done 2026-11-23:
      proven first - a library IAE (mocked) inside IssueController came back as
      400 with the internal message. `DomainValidationException` (not an IAE
      subclass) for client-input rules; internal preconditions stay IAE -> 500;
      IAE handlers removed from the 4 module advices, one domain handler in
      GlobalExceptionHandler. Raw input no longer echoed in messages.)*
- [x] **1.7 Domain events publish inside the transaction.** *(done 2026-11-23,
      ADR-008: no listener exists yet, so the fix is a guard. ArchUnit rules
      (test scope) forbid plain @EventListener on domain events and require
      AFTER_COMMIT; self-test proves they fire. Measured: plain listener
      failure -> 500 + registration rolled back; AFTER_COMMIT failure -> 201,
      logged, side effect lost (Phase 5 outbox).)*
- [x] **1.8 Layering smell.** *(done 2026-11-23: all CLAUDE.md architecture
      rules are now tests (`architecture.LayeringArchitectureTest`, ArchUnit):
      shared -> no context; domain -> no outer layer; application -> no Spring
      Data / infrastructure; Spring Data only in infrastructure.persistence;
      domain repositories are interfaces; contexts talk only via application.
      Only violation found was this one: `TokenValidator` + `InvalidTokenException`
      moved to `shared.security` (shared defines the port, identity implements
      it). Non-vacuity check + manual mutation test confirm the rules bite.)*
- [x] **1.9 JWT hygiene.** *(done 2026-11-23, ADR-009: HS256 pinned both
      ways; iss/aud/jti/exp/iat required (exp was optional = never expires);
      30 s skew; no PII in tokens (`/me` loads from DB; deactivated -> 401);
      `JwtSecretGuard` refuses the dev secret outside no-profile/dev/test,
      incl. `docker`. Also fixed: token without `sub` was an NPE -> 500.
      Open: deactivation not immediate on id-only endpoints until Phase 2
      revocation.)*
- [x] **1.10 Real concurrency test for ADR-002.** *(done 2026-11-23: 10
      simultaneous writers over real Tomcat + Postgres, 20 rounds: always 1x 200
      + 9x 409 with the winner's version. Mutation test (version check removed)
      -> all 10 "win", test fails. Details appended to ADR-002.)*
- [x] **1.11 Tenant tests missing.** *(done 2026-11-23:
      `TenantIsolationIntegrationTest` - attacker is a member of another REAL
      org; read/create/change of org, project, issue: response byte-identical
      to nonexistent id (status, headers, body minus timestamp) and DB
      untouched. Mutation-tested (3 mutants); one survived and exposed a gap:
      with a WRONG version, a tenant check placed after the UPDATE would leak
      a 409 + the victim's version. Test added. Production code was already
      correct - no change. `GET /me` has no org context by design.)*
- [x] **1.12 Optimistic-locking coverage.** *(done 2026-11-23 as a guard - the
      edits are Phase 2: ArchUnit forbids state-writing public methods on
      `Issue` (load-modify-save) and any `@Modifying` issue query that doesn't
      check AND bump `version`. Self-tested + production mutation tested.)*

- [x] **1.13 Unused Redis takes the whole health DOWN.** *(done 2026-11-23,
      ADR-006: starter removed until first use; Netty/lettuce gone; guard test
      `HealthIntegrationTest`.)* Found 2026-11-23 (CI has
      no Redis -> `/actuator/health` 503). No code uses Redis yet, but
      `spring-boot-starter-data-redis` adds a health indicator to the root
      health. A Redis outage would pull every instance out of a load balancer
      that checks `/actuator/health`. Options: drop the starter until a feature
      needs it (also removes lettuce/netty and the Netty CVE override), or
      `management.health.redis.enabled=false` / keep it out of readiness.
      Also: integration tests should be hermetic (Redis Testcontainer) once
      Redis is used.
- [x] **1.14 API error text depends on the server's OS locale.** *(done
      2026-11-23, ADR-010: fixed English locale; `fieldErrors` is now a sorted
      list of {field, code, message} - the map also dropped all but one
      violation per field, in random order.)*

## Phase 2 - Complete the core domain (Identity / Org / Project / Issue)

The schema already has most of these tables; no code uses them yet.

- [x] **2.1 Listing & pagination** *(done 2026-11-23, ADR-012: keyset cursor
      pagination for `GET /organizations`, `GET /organizations/{id}/projects`,
      `GET /projects/{id}/issues` (status/priority/assignee filters, created/
      updated sort). V3 composite indexes; proven: stable under inserts,
      timestamp ties (mutation-tested), no N+1, EXPLAIN shows index seek with
      no Sort. Also fixed: enum parsing used the default locale
      (`toUpperCase()` breaks under a Turkish locale).)*
- [x] **2.2 Organization members:** *(done 2026-11-23, ADR-013: V4 permission
      matrix, `requirePermission` (404 stranger / 403 member), project.create
      enforced; add/re-role/remove/leave + paginated member list; "at least
      one OWNER" holds under concurrency via an organization row lock -
      mutation test without the lock: zero owners in 10/10 rounds. Events
      MemberRoleChanged / MemberRemovedFromOrganization.)*
- [x] **2.3 Project members enforcement:** *(done 2026-11-23, ADR-014: per-project
      visibility ORGANIZATION | PRIVATE (owner decision: both, new projects
      PRIVATE, existing ones ORGANIZATION). One enforcement point
      (ProjectAccessService) covers projects and issues; byte-identical 404;
      project members API; leaving the org drops project memberships
      (mutation-tested: without it, re-joining restored private access).)*
- [x] **2.4 Issue editing:** *(done 2026-11-23, ADR-015 - owner chose A+A: fixed
      workflow in IssueStatusTransitions (409 invalid_transition with allowed
      targets), partial edit + assign, all version-checked; single assignee,
      issue_assignees dropped (V7); assignees who lose project access are
      unassigned (3 triggers). Found: exceptions across @Transactional beans
      silently rolled back the unassignment - visibility rule is now one
      exception-free boolean.)*
- [x] **2.5 Comments and labels:** *(done 2026-11-23, ADR-016: comments
      (author-only edit, version-checked; author or manager deletes; plain
      text verbatim), project labels (case-insensitive unique names, #RRGGBB),
      idempotent apply/remove (ON CONFLICT), labels in issue responses
      batch-loaded. Mutation-tested: authorship, idempotency, N+1.)*
- [x] **2.6 Soft delete / archive** *(done 2026-11-23, ADR-017 - owner chose A+A:
      projects archived (read-only, hidden by default, restorable; all 13
      content writes -> 409 project_archived, governance still allowed);
      issues moved to a manager-only trash (version-checked, uniform 404,
      restorable); purge deferred to Phase 12. Mutation-tested.)*
- [x] **2.7 Issue keys:** *(done 2026-11-23, ADR-018: per-project counter taken
      with UPDATE ... RETURNING in the insert's transaction (no gaps on
      rollback); V10 backfill; keys in responses; lookup by key with uniform
      404; project keys immutable. Mutation: naive max+1 -> 500s in 5/5
      concurrent rounds.)*
- [x] **2.8 Identity extras** *(done 2026-11-24, ADR-019: single-use hashed
      tokens; verification, forgot/reset (always 202), change password and
      deactivate (both need the current password); sole OWNER cannot
      deactivate; mail via a port, after commit, async; Mailpit locally and in
      tests. Mutation: 6/7 killed, 1 equivalent. Gaps: JWTs not revoked,
      deactivated OWNER still counts.)*
- [x] **2.9 Cross-context project summary** *(done 2026-11-24: the access
      check returns a `ProjectRef` (id, org, key, archived) -
      `refForMember` / `refForManager` / `refForWrite` / `visibleRef`; issue
      code gets keys from it via `IssueView` / `ProjectIssuePage`, and
      `ProjectIssueKeys.keyOf` is gone. Listing budget 6 -> 5; the old code
      fails the new budget.)*

## Phase 3 - Identity done properly (brief section 9)

- [x] **3.1 Refresh tokens** *(done 2026-11-24, ADR-020: opaque, hashed in
      Postgres, rotation with families, reuse revokes the family, logout,
      password change/reset and deactivation revoke all sessions; access
      token 60 -> 15 min. Concurrent refresh: exactly one wins, family
      revoked. Mutation 8/8.)*
- [x] **3.2 OAuth2 / OIDC / PKCE** *(done 2026-11-24, ADR-021: Resource
      Server for one external IdP - RS256/ES256 via JWKS, iss+aud pinned,
      JWKS refetch cooldown; JIT provisioning keyed by (issuer, subject),
      verified e-mail required, NO auto-link to an existing local account.
      Keycloak 26.4.2 in docker compose with a PKCE-S256-only public client.
      Mutation 7/7; manual end-to-end PKCE run against real Keycloak.)*
- [x] **3.3 Tenant context** *(done 2026-11-24, ADR-022: the tenant is the
      organization of the addressed resource, recorded by
      `OrganizationAccessService` when it GRANTS access - never a header or
      claim; one tenant per request (a second one fails loudly);
      `tenant_id` + `user_id` in the MDC and every log line; cleared in the
      filter's finally. Mutation 6/6.)*
- [x] **3.4 Rate limit login/register + lockout** *(done 2026-11-24,
      ADR-023: per-account throttle in Postgres - 5 attempts / 15 min per
      e-mail, counted atomically BEFORE the password check, identical for
      unknown e-mails, cleared by success or password reset; per-IP limits on
      every public auth route (in memory, per instance - Phase 7 replaces);
      60 s mail cooldown for forgot/resend. Mutation 8/8. The burst test found
      a pool deadlock from nesting REQUIRES_NEW - fixed.)*

## Phase 4 - Audit log (brief section 12)

- [x] **4.1-4.4** *(done 2026-11-24, ADR-024)*: `audit` context over
      `audit_events`; 16 event types recorded from integration events (moved
      to `<context>.application.event`) **in the business transaction**
      (BEFORE_COMMIT - "no audit, no action", the one exception to ADR-008);
      tenant from the event or `TenantContext`; metadata ids/enums only (no
      user text, no e-mails); append-only by trigger (UPDATE/DELETE/TRUNCATE
      refused; hash-chaining deferred, see ADR); `USER_REGISTERED` has a NULL
      tenant (platform event); `GET /organizations/{id}/audit-events` with
      `audit.read` (OWNER/ADMIN), keyset + filters + EXPLAIN-checked index.
      Mutation 8/8.
- [x] **4.5** *(done 2026-11-24, ADR-024 "Coverage")*: labels, comment
      edit/delete and account security (login, logout, password change/reset,
      deactivation, e-mail verified, refresh-token reuse, OIDC provisioning) -
      30 types; idempotent writes audited only on real change; failed logins
      and routine refreshes deliberately not recorded.
      `AuditCoverageArchitectureTest` fails on any unmapped integration event.
      Mutation 7/7.

## Phase 5 - Event-driven core (brief sections 13-15)

- [x] **5.1 Outbox pattern** *(done 2026-11-24, ADR-025: `IntegrationEvent`
      marker; `OutboxWriter` BEFORE_COMMIT in the business transaction;
      `OutboxRelay` polls with `FOR UPDATE SKIP LOCKED`, one transaction per
      event, consumers run inside it; exponential retry, dead after 10,
      poison dead at once; request tenant/caller replayed; no ordering
      guarantee - consumers decide from current state; 7-day retention.
      Reconciliation and departure cleanup moved to the outbox; fixed a
      cross-tenant reconciliation bug on the way.)*
- [x] **5.2 RabbitMQ** *(done 2026-11-24, ADR-027 +
      `docs/learning/rabbitmq-vs-kafka.md`: RabbitMQ 4.1.4 in compose; the
      outbox relay publishes to topic exchange `nexus.events`
      (`<context>.<Event>`), persistent, publisher confirms; broker outage =
      transient (attempt given back, never dead), bounded RPC waits;
      `EventSubscription` = durable queue + TTL retry queue + DLQ, manual
      ack, poison to DLQ; a consumer is local OR remote, never both; broker
      health does not affect API health.)*
- [x] **5.3 Idempotency** *(done 2026-11-24, ADR-028: `processed_events`
      written in the consumer's transaction - relay and broker listeners go
      through `ProcessedEvents.consumeOnce`, duplicates skipped; deliberate
      duplicate tests on both paths. `Idempotency-Key` on authenticated
      POST/PUT/PATCH/DELETE: per user, replay with `Idempotent-Replayed`,
      422 on reuse, 409 while in progress, 5xx releases the key, public auth
      routes excluded.)*
- [x] **5.4 Notification bounded context** *(done 2026-11-24, ADR-029:
      `notifications` (ids only); assignee / assignee+creator / explicit
      project members, never the actor, access checked at delivery; fed by
      RabbitMQ queue `nexus.notifications` or locally by the relay when
      messaging is off; `/me/notifications` keyset + unread count + read /
      read-all; departure deletes that org's notifications. Email later.)*
- [x] **5.5 Workers** *(done 2026-11-24, ADR-030: one artifact, role chosen
      at startup - `nexus.runtime.roles` = `api`, `worker` or both (default).
      Worker-only instances answer only health probes; api-only instances
      never relay or consume. Compose profile `app` runs `api` + `worker`
      from the same image; `--scale worker=N`.)*

## Phase 6 - Realtime (section 16) and Cache (section 17)

- [x] **6.1 WebSocket gateway** *(done 2026-11-24, ADR-031: STOMP at `/ws`,
      token in the CONNECT frame (never the URL), `/topic/projects/{id}`
      only if visible, `/user/queue/notifications`; access re-checked on
      every outgoing message; token expiry stops delivery; ids-only payloads
      after commit. Single instance until 6.2.)*
- [x] **6.2 Multi-instance fan-out** *(done 2026-11-24, ADR-032: Redis
      Pub/Sub channel `nexus:realtime`; every api instance subscribes and
      delivers to its own sessions; `nexus.realtime.fanout` = local/redis
      (docker profile: redis). Proven with two real instances in one test.
      Principal propagation for WebSocket was solved in 6.1 (session ->
      user registry).)*
- [x] **6.3 Cache-aside** *(done 2026-11-24, ADR-033: `CacheAside` with
      TTL + jitter, single-flight stampede protection, negative caching,
      invalidation now + after commit + across instances (Redis), per-key
      generation against the stale-put race, Micrometer metrics. Applied to
      project facts (the issue-request and realtime hot path): GET
      /issues/{id} 5 -> 4 statements. Membership/permissions not cached -
      that is 6.4.)*
- [x] **6.4 Cached authorization lookups** *(done 2026-11-24, ADR-034:
      organization membership + permissions in ONE cached query, TTL 10 s;
      used ONLY in read-only transactions - writes always ask the database,
      so a stale entry can never authorize a write; every membership change
      invalidates at once (and across instances). Worst case if an
      invalidation is lost: reads lag up to 10 s. Project memberships
      deliberately uncached (V19 cascade). GET /issues/{id}: 5 -> 3
      statements.)*

## Phase 7 - Rate limiting (section 18)

**Status 2026-11-24: all done (7.1-7.3).**

- [x] **7.1** *(done 2026-11-24, ADR-035)* Three in-memory implementations: fixed window, sliding window,
      token bucket; unit-tested and benchmarked against each other.
- [x] **7.2** *(done 2026-11-24, ADR-036)* Redis-backed distributed limiter (Lua script for atomicity),
      applied per user / per tenant / per IP; `429` with `Retry-After`.
- [x] **7.3** *(done 2026-11-24, ADR-037: the per-IP auth limits run on the
      distributed store as sliding windows; comparison in
      `docs/learning/rate-limiting.md`)* Apply to `/auth/*` first. Document the comparison in
      `docs/learning/`.

## Phase 8 - Operations domain (sections 19-20)

**Status 2026-11-25: all done (8.1-8.5).**

- [x] **8.1 Environments** model (the brief lists "ambientes"). *(done 2026-11-25,
      ADR-038: new `deployment` context; per-project environments with a slug
      name and a tier, version-checked edits, archive/restore, max 50 per
      project under the project row lock; V22.)*
- [x] **8.2 Deployment engine:** *(done 2026-11-25, ADR-039: one step per
      event, decided from current state; conditional UPDATEs; rollback to the
      last SUCCEEDED release; one in flight per environment (partial unique
      index); simulated executor driven by semver build metadata; RabbitMQ
      path tested; V23.)* command -> outbox -> RabbitMQ -> worker ->
      build -> test -> artifact -> deploy -> health check -> **rollback on
      failure**. Define the deployment state machine; start with a fake/
      simulated executor, real integrations later.
- [x] **8.3 Incident management:** *(done 2026-11-25, ADR-040: INCIDENT-n per
      organization from an atomic counter; strict workflow with version
      checks; timeline with verbatim notes; alert rules opening one
      unresolved incident per rule under a row lock; V24.)* auto-create from a metric rule
      (e.g. `error_rate > 5%`), `INCIDENT-n` keys, state machine
      OPEN -> ACKNOWLEDGED -> INVESTIGATING -> MITIGATED -> RESOLVED, full
      timeline history.
- [x] **8.4 Teams** (listed in the brief's feature set): model and APIs. *(done
      2026-11-25, ADR-041: organization-scoped teams, `team.manage` for OWNER
      and ADMIN, idempotent membership bound to the organization membership
      (cascade, V19 pattern), member cap under the team row lock; V25.)*
- [x] **8.5 Automations** (listed in the brief): rules engine, out of scope
      until 8.2/8.3 exist - write an ADR before starting. *(done 2026-11-25,
      ADR-042: closed triggers/actions, acyclic by construction, exactly once
      per (automation, event) via a claimed run; V26.)*

## Phase 9 - Observability (sections 21-22)

**Status 2026-11-25: all done (9.1-9.5).**

- [x] **9.1** *(done 2026-11-25, ADR-044: `RequestContextTags` writes MDC + span
      attributes together; one `nexus.event.delivery` span + timer per delivered
      event.)* Every request carries `trace_id`, `span_id`, `tenant_id`,
      `user_id` (MDC + trace attributes; log pattern already has trace/span).
- [x] **9.2** *(done 2026-11-25, ADR-045: W3C traceparent through outbox (V27) and
      AMQP; JDBC + Lettuce spans; `otel` profile exports traces/metrics/logs; compose
      profile `observability`; verified live in Tempo, Prometheus and Loki.)* Add to compose: OpenTelemetry Collector, Prometheus, Grafana,
      Loki, Tempo. Trace across HTTP -> Postgres -> RabbitMQ -> worker ->
      Redis.
- [x] **9.3** *(done 2026-11-25, ADR-046: postgres/redis exporters + rabbitmq_prometheus;
      4 provisioned dashboards, every one of the 39 queries proven against live data.)* Dashboards: API (rps, p50/p95/p99, errors), DB (connections,
      query latency, locks, slow queries), Redis (hit rate, memory, ops),
      RabbitMQ (queue depth, consumer/publish rate, retries, DLQ).
- [x] **9.4** Alert rules feeding Incident auto-creation (8.3). *(done 2026-11-25, ADR-047:
      6 Prometheus rules -> Alertmanager -> `POST /integrations/alertmanager` (own token scheme)
      -> incidents in the operations project; one unresolved per alert; verified live.)*
- [x] **9.5** *(done 2026-11-25, ADR-048: `nexus.business.events{type}` from every integration event,
      after commit; `nexus.api.errors{status,code}` from every error body; Business dashboard.)* Custom business metrics (issues created, conflicts 409, login
      failures, cache hits).

## Phase 10 - AI (sections 23-24) - only after the above

- [x] **10.1** Provider abstraction; start with Ollama (local), cloud later.
      *(ADR-049: own `ChatModel` port, `nexus.ai.provider=none|ollama`, one
      deadline per exchange + byte cap, metrics without content; the Phase 10
      security model. Cloud providers need their own ADR.)*
- [x] **10.2** Tool calling only: `get_project, get_issue, search_issues,
      get_incidents, get_deployments, get_metrics, get_audit_events`. The LLM
      never touches the database; every tool call goes through the same
      `*AccessService` tenant checks as the REST API, with the *end user's*
      identity. *(ADR-050: `POST /projects/{id}/assistant/questions`; read
      models per context with boolean access checks; no transaction around the
      model; bounded rounds/calls/results; audited without content. Verified
      live with qwen2.5:0.5b. `get_metrics` values from Mimir, one tenant per
      organization: ADR-052.)*
- [x] **10.3** RAG over tenant-scoped data (per-tenant index/partition).
      Done 2026-11-26 (ADR-054): pgvector in Postgres, exact search inside the
      scope's project, `find_related_issues`, indexing off the transaction.
- [x] **10.4** AI security test suite, documented in `docs/security/`:
      prompt injection, data exfiltration, tool abuse, privilege escalation,
      cross-tenant access. Done 2026-11-26 (ADR-055):
      `docs/security/ai-security-tests.md`, kept honest by `AiSecurityCatalogTest`.

## Phase 11 - Frontend (section 31) - deliberately late and ugly first

- [x] **11.1** `apps/web` Next.js + TypeScript: login, projects, issues only.
      Must send `expectedVersion` and handle `409` (reload + retry UX).
      Done 2026-11-26 (ADR-056, ADR-057): BFF with httpOnly cookies, single-flight
      refresh, conflict UX; e2e smoke test `apps/web/e2e/smoke.mjs` (not in CI yet).
- [x] **11.2** Generate the API client from OpenAPI (see 12.1). Done with 11.1:
      `openapi-typescript` + `openapi-fetch`, staleness checked in CI.
- [x] **11.3** Realtime updates once Phase 6 exists. Polish last.
      Done 2026-11-26 (ADR-058): SSE bridge to the STOMP gateway, token stays on
      the server; live issue list, change notice on the issue page.
- [x] **11.4** A real design, requested by the owner. Done 2026-11-30 (ADR-068):
      GitHub-like layout with Nexus's own identity, light and dark themes, filters,
      comments that never reset an open editor. Still React, with no UI library.
- [x] **11.5** A dashboard for each organization. Done 2026-11-30 (ADR-069): three overview
      endpoints over the projects the caller can see, index V34, API contract 1.2.0.
- [x] **11.6** Notifications in the header, with an inbox page. Done 2026-11-30 (ADR-070):
      the background count never renews the session.
- [x] **11.7** The rest of the API in the web client. Done 2026-11-30 (ADR-073): settings, roles,
      trash, account, environments, simulated deployments, incidents, alert rules, automations,
      teams, audit log and assistant.
- [x] **11.8** Moving between platforms. Done 2026-12-01 (ADR-074): repository link with a Code
      button, import from files (GitHub, GitLab, CSV, Nexus) with a preview and no duplicates,
      export, migration V36, API contract 1.3.0.
- [x] **11.9** Large organizations. Done 2026-12-01 (ADR-075): project search and archived list,
      incidents of the whole organization, repeated failures as notes, assignee search, clearer
      alert titles, migrations V37 and V38, API contract 1.4.0.
- [x] **11.10** Glass and motion. Done 2026-12-01 (ADR-076): floating glass header, tabs and
      menu, short animations, and settings for less motion or transparency respected.

## Phase 12 - Platform, delivery, hardening

- [x] **12.1 API documentation:** springdoc-openapi, committed spec in
      `docs/api/`, examples for the 404-uniformity and 409 conflict contracts.
      *(ADR-051: `docs/api/openapi.json` checked in CI, versioned with
      `nexus.api.version` (MAJOR on removals); security mirrors
      `PublicEndpoints`; real 201/202/204; `Problem` schema; stable operation
      ids.)*
- [x] **12.2 Docker image** build in CI -> registry -> deploy (the CI has the
      `docker build` step only on `main`; nothing is pushed).
      Done 2026-11-26 (ADR-061, `docs/operations/images.md`). API and web images are built
      and scanned on every run; a push to develop/main publishes THOSE bytes to GHCR as
      `sha-<commit>` + branch, from a job that runs no commit code and alone holds
      `packages: write`. `release.json` pins the digests. Web image: Next standalone,
      294 MB (was 749 MB). Deploy CONSUMES `release.json`; its target arrives with 12.3.
      The e2e against both images found a real 11.3 bug (stream budget reset on refresh,
      PR #103).
- [x] **12.3 Kubernetes** (`infrastructure/kubernetes`): Deployment, Service,
      Ingress, HPA, rolling update, readiness/liveness (Actuator probes are
      already enabled), resource limits. Config/secret handling (the dev JWT
      secret must never ship).
      Done 2026-11-26 (ADR-062, `infrastructure/kubernetes/README.md`). Kustomize base +
      kind/production overlays; namespace enforces Pod Security restricted; deny-by-default
      NetworkPolicy (what makes trusting XFF from the pod network safe); secrets out of band.
      `test/kind-e2e.sh` (CI job "Kubernetes (kind)", on the scanned images): server-validated
      policy, PSA enforced, rollout, ingress, intruder pod refused, browser e2e through the
      ingress, rolling restart with 0 failed requests. It found that 2 web replicas logged
      users out (refresh reuse) - fixed by the ADR-020 grace window (owner's choice).
- [ ] **12.4 Terraform** (`infrastructure/terraform`): network, database,
      cache, messaging, kubernetes, monitoring; document plan/apply/destroy.
      Cloud target (AWS per the brief) and cost guardrails first.
- [x] **12.5 Dependency and image scanning** gating CI (OWASP
      dependency-check or Trivy), secret scanning, Dependabot/Renovate.
      Done 2026-11-26 (ADR-059): gitleaks over full history, Trivy image + Dockerfile
      gates on every run, digest-pinned scanners and base images, Dependabot.
- [x] **12.6 Migrations in production:** zero-downtime migration rules
      (expand/contract), Flyway `validate` on boot, rollback story.
      Done 2026-11-26 (ADR-060): `docs/operations/migrations.md`, migration linter
      after V30, `lock_timeout` on Flyway's own connections, hardened Flyway config.

## Phase 13 - Performance and chaos (sections 27-28)

- [x] **13.1 k6 load tests** (`tests/load`): 100 / 1,000 / 5,000 / 10,000
      concurrent users. Report p50/p95/p99, RPS, error rate, CPU, memory -
      and *explain why*. Never claim a number without the measurement.
      Done (ADR-063, `docs/performance/2026-11-27-baseline.md`).
      - **Lab:** one api pod at its k8s limits; every container on its own cpuset; k6 on the same
        network.
      - **Capacity:** one pod serves ~1,000 users (~1,000 RPS, p50 5 ms). It is CPU-bound;
        each request costs 0.21 ms of DB time.
      - **Past the knee, throughput COLLAPSES** (10,000 VUs: 484 and 67 RPS in two runs).
        Nothing sheds load.
      - **Found by the profile:**
        - an exception per request (Lua script resource check);
        - a thread per Redis message;
        - Serial GC in the 1 GiB pod;
        - JDBC observation at ~21 % of the CPU.
      - These are the input for 13.2.
- [x] **13.2** Tune from findings (HikariCP pool size, indexes, N+1,
      caching, virtual threads vs. platform threads).
      - Done 2026-11-27, ADR-064, report `docs/performance/2026-11-27-tuning.md`.
      - Fixes, found with JFR:
        - the rate limiter's Lua script was re-read on every request, throwing inside the jar;
        - Redis Pub/Sub created a thread per message;
        - JDBC observation of connections and result sets took about a fifth of the CPU;
        - Hibernate 7 logged e-mails from duplicate-key errors.
      - Result for one pod, measured on the same lab:
        - 1,000 VUs: p95 64-153 ms -> about 9 ms;
        - 5,000 VUs: 799 / 397 RPS -> 1,189 / 1,220 RPS;
        - 10,000 VUs: 484 / 67 RPS -> 916 / 717 RPS.
      - Kept, after measuring the alternatives:
        - Serial GC (G1 within the noise, Parallel worse);
        - pool 10 (about 1 active connection on average);
        - platform threads: virtual threads failed 85 % at 5,000 VUs with no concurrency limit
          in front of the pool.
      - No N+1 and no slow query, so no index or cache change.
- [x] **13.3 Chaos** (`tests/chaos`): kill API instance / worker / Redis /
      RabbitMQ, add latency, drop packets, fill disk, CPU stress. Report per
      experiment: Failure, Impact, Detection, Recovery, Root Cause, Fix.
      - Done 2026-11-27, ADR-065, report `docs/chaos/2026-11-27-chaos.md`.
      - The lab: two api pods behind an ingress with ingress-nginx's defaults, readiness as in
        Kubernetes, and detection judged by the repository's own alert rules. Nine experiments,
        two runs each.
      - What held: no acknowledged write was lost in any of the 9 experiments, and the API
        recovered within 1 s of every fault's removal.
      - Six findings, F1-F6 (the fixes are 13.4).
- [x] **13.4** Resilience features the chaos findings will demand: circuit
      breakers, retries with jitter, timeouts, bulkheads. From 13.3:
      - F1: a short timeout for the Redis rate limiter, and no pooled connection held while the
        tenant limit waits (a hung Redis froze the API for about 4 s);
      - F2: a breaker or bounded executor on the realtime publish (a hung Redis stalled event
        delivery: backlog about 2,000);
      - F3: the ingress' connect timeout goes to 1 s, plus an unavailable-replicas alert (a lost
        pod cost up to 10 s of near-zero throughput);
      - F4: SQLSTATE class 53 -> 503; subscription retries with exponential backoff and jitter
        (5 x 10 s outlasted by a 60 s outage -> DLQ); the relay logs a DB outage once;
      - F5: a `nexus.outbox.lag` gauge plus an alert (a dead worker was invisible);
      - F6: the relay logs a broker outage once, not per event (3,226 WARN lines in 60 s).
      - Done when `tests/chaos` re-runs show each finding fixed: a before/after pair.
      - Done 2026-11-27 (ADR-066, docs/chaos/2026-11-27-resilience.md). Two re-runs:
        - F1/F2: Redis p99 2 s -> 8-254 ms, backlog 1,940 -> 14;
        - F3: lost pod p99 5 s -> 1 s, about 45 RPS instead of near zero;
        - F4: disk-fill 0 x 500 (was 108-325), DLQ 0;
        - F5: `NexusOutboxLagging` pending at about 70 s;
        - F6: 3,187 -> 30 WARN lines.
        - Still open: the unavailable-replicas alert needs kube-state-metrics (k8s README).

## Phase 14 - Documentation (continuous, not at the end)

- [x] **14.1** `docs/learning/` entries as each topic is implemented:
      `01-postgresql`, `02-redis`, `03-rabbitmq`, `04-outbox`,
      `05-idempotency`, `06-kubernetes`, `07-observability`,
      `08-distributed-systems` (first candidate right now: optimistic
      locking / the `@Version` + bulk update cache gotcha).
      - Done 2026-11-30: all eight notes. They were written together from ADRs, tests and
        reports, not as each topic was built. Each lesson names its source. The "Your turn"
        questions are for the owner to answer.
- [x] **14.2** C4 level 2 (container) diagram once a worker/broker exists;
      keep `docs/architecture/system-context.md` honest about built vs.
      planned.
      - Done 2026-11-30: `docs/architecture/container-view.md` (new) and
        `system-context.md` (rewritten; it still described Sprint 0). Every
        connection names the code behind it.
- [x] **14.3** `docs/security/`: threat model (STRIDE) for the tenancy model;
      the AI security report (10.4).
      - Done 2026-11-30: `docs/security/threat-model.md`. Every control names its test, and
        `ThreatModelCatalogTest` checks that each one exists. The AI report is
        `docs/security/ai-security-tests.md` (10.4).
      - `TenantRouteSweepIntegrationTest` attacks every contract operation that takes an id, in
        the path, the body or a filter. It found no leak. 11 of 11 mutants were caught, one of
        them only after a fix to the sweep. The seven existing test classes run with it missed one.
      - Open risks, each needing a decision: no row-level security (R1), no Redis password or
        TLS (R2), unrestricted egress (R3), the app uses the database owner's account (R4), and
        no purge of old refresh tokens and login throttles (R10). Those two are purged since
        2026-11-30 (ADR-071). R10 now covers only old account link tokens.
        R2 is reduced since 2026-11-30 (ADR-072): only RabbitMQ is left.
- [x] **14.4** `docs/operations/` runbooks; `docs/incidents/` post-mortems
      from chaos runs; `docs/performance/` load-test reports.
      - Done 2026-11-30: a runbook for every alert (`docs/operations/runbooks.md`, checked by
        `AlertRunbooksTest`) and three post-mortems, marked as exercises. The load reports are
        from 13.1 and 13.2.
      - Found while writing the runbooks: no alert reported dead outbox events. Added
        `nexus.outbox.dead`, `NexusOutboxDeadEvents` and V31 (ADR-066 amendment). The alert
        fired in an end-to-end test.
      - Also found: the documented recovery for a failed `CREATE INDEX CONCURRENTLY` did not
        work. `docs/operations/migrations.md` now has tested steps.
      - Done later on 2026-11-30: a dead event that must not be replayed can be dismissed
        (V32 and V33, ADR-066 amendment).
      - Still open, with 12.4: a database disk alert, and monitoring in Kubernetes.
- [x] **14.5** README final form per brief section 35
      (Architecture -> Decisions -> Implementation -> Testing -> Security ->
      Observability -> Performance -> Chaos -> Production).
      - Done 2026-11-30: from 2,533 to about 250 lines. The quick start was run exactly as
        written. The details are in `docs/reference/`, and most of those pages have not been
        checked since 9.4.
      - New: `docs/known-gaps.md` and `docs/adr/README.md` (checked by `AdrIndexTest`).

---

## Suggested next 5 sessions

1. Phase 0 entirely (build, fix compile errors, green CI).
2. Phase 1.1-1.4 (auth deny-by-default, error handling, race 409s, timing).
3. Phase 2.1-2.2 (listing + org members + permissions).
4. Phase 4 (audit) -> Phase 5.1 (outbox) with the duplicate-delivery test.
5. Phase 3.1 (refresh token rotation + reuse detection).

## Open design questions to settle (each deserves an ADR)

- Pagination style (cursor vs. offset).
- Authorization model beyond membership: roles only, or permissions + RBAC
  with resource-level rules? Where is it enforced?
- Tenant identification on each request.
- Own authorization server vs. external IdP.
- Audit `tenant_id` for pre-tenant events (user registration).
- Soft delete vs. hard delete, and retention.
- Whether Notification/Audit consumers stay in-process or become the first
  extracted worker.

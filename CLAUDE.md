# CLAUDE.md - Nexus

Multi-tenant Distributed Engineering & Operations Platform. Read
`docs/ROADMAP.md` for what to do next, `docs/adr/` for why things are the
way they are, `README.md` for the vision.

## How to work with me (the owner)

- I am the engineer; you are the Staff Engineer / mentor. When I bring a
  hypothesis ("I think it works like X"), critique it, find edge cases,
  propose tests - don't just write the code. When I ask you to build, build,
  but say what you decided and why in a few lines.
- Backend first. The web client (`apps/web`) has a real design since ADR-068
  (the owner's decision): React, plain CSS variables in `globals.css`, shared parts in
  `src/ui`, text in English. No UI library, external font or CDN without a new ADR.
- Modular monolith (ADR-001). Do NOT split into microservices.
- Every important decision gets an ADR in `docs/adr/` (next number: ADR-077; 067 is taken by `prototype/r1-rls`), listed in
  `docs/adr/README.md` (`AdrIndexTest`). The README stays short: details go in `docs/reference/`,
  and anything missing goes in `docs/known-gaps.md`.
- Be honest about what was verified. "Compiled and tests passed" and "looks
  right" are different claims; say which one it is.

## State of the project

Phases 0 and 1 done (2026-11-23). Spring Boot 4.2 / Framework 7 / Hibernate 7 /
Jackson 3 / Tomcat 11 (ADR-011). Implemented:
Identity (register, login, JWT access token, `GET /me`, e-mail
verification, password reset/change, deactivation - ADR-019), Organization,
Project, Issue (with version-checked status change, ADR-002). Tenant chain:
Issue -> Project -> Organization via `*AccessService.getForMember`.
Sessions: 15-min JWT + rotating refresh tokens (`/auth/refresh`,
`/auth/logout`, ADR-020). Also an OIDC Resource Server for one external IdP
(Keycloak in docker compose, ADR-021).

## Architecture rules

Enforced as tests in `architecture.LayeringArchitectureTest` (ArchUnit) -
if you change a rule here, change the test.

- Package per bounded context under `com.nexus.api`:
  `domain/{model,valueobject,event,repository}`, `application/{command,query,service}`,
  `infrastructure/{persistence,security,messaging}`, `interfaces/{rest,websocket}`.
- ONE public type per file (Java requires it; don't merge files).
- Domain repositories are interfaces; Spring Data lives in
  `infrastructure/persistence` behind an `*Adapter`. `application` never
  imports Spring Data.
  Only exception (ADR-032/033): `*.infrastructure.messaging` may use Spring
  Data REDIS as a Pub/Sub transport - never JPA or repositories.
- Cross-context calls go through the other context's APPLICATION services
  only (e.g. Project calls `OrganizationAccessService`), never its
  repositories or entities. Reference other contexts' aggregates by UUID,
  never by JPA relation.
- Entities carry the minimal JPA annotations directly (no duplicate JPA
  entity class). Value objects (`Email`, `Slug`, `ProjectKey`) use
  `@Converter(autoApply = true)`.
- Unique constraints that map to a 409: the repository adapter does
  `saveAndFlush` and translates ONLY that `uq_*` constraint via
  `shared.infrastructure.persistence.UniqueConstraints` into the same domain
  exception as the service's `existsBy...` pre-check (ROADMAP 1.3). The
  pre-check alone is racy; a catch in the service never sees the violation
  (INSERT happens at commit).
- A request carrying `Idempotency-Key` runs in ONE transaction opened by
  `IdempotencyKeyFilter` (ADR-028): every service joins it, an exception in
  any of them marks the whole request rollback-only, and the response is
  stored in the same commit. Do not rely on per-service transaction
  boundaries in controllers.
- Never call a `REQUIRES_NEW` method from INSIDE a transaction on a hot path:
  each request then holds two pool connections and a burst deadlocks the pool
  (ADR-023). Commit the independent part first, then open the main
  transaction (see `ThrottledLogin`).
- Never catch an exception thrown by another `@Transactional` bean and carry
  on: it marks the transaction rollback-only and your writes are silently
  undone at commit. Use boolean checks (`canSee`, `isMember`, `hasPermission`).
- Other contexts learn about a project only through the `ProjectRef` returned
  by the access check (`refForMember`/`refForWrite`/`visibleRef`) - never a
  second project read for its key (ROADMAP 2.9).
- Issue workflow lives only in `IssueStatusTransitions` (ADR-015).
- Sequences (issue numbers): atomic `UPDATE ... RETURNING` counter in the
  same transaction as the insert - never `max + 1` (ADR-018). Project keys
  are immutable.
- Issue mutations: only version-conditioned UPDATEs (ADR-002), never
  `issue.setX(); save(issue)` - enforced by `architecture.OptimisticLockingArchitectureTest`.
- E-mail only through `shared.application.mail.TransactionalMailer`
  (after commit, async, ADR-019) - never send inside a transaction, never put
  a one-time secret in an event. Account tokens: random 256 bits, store only
  the SHA-256, consume with a conditional UPDATE.
- Domain events: consume only with `@TransactionalEventListener` (AFTER_COMMIT),
  enforced by `architecture.EventListenerArchitectureTest` (ADR-008). A
  listener that writes must call services with `REQUIRES_NEW`. TWO exceptions
  record BEFORE_COMMIT, in the business transaction: `audit.application`
  (ADR-024) and `shared.infrastructure.outbox` (ADR-025).
- Cross-context REACTIONS are `IntegrationEventConsumer`s fed by the outbox
  relay (ADR-025), not AFTER_COMMIT listeners: at least once, unordered -
  idempotent, decide from current state, stay inside the event's tenant.
  Integration tests run with the relay off and call `OutboxRelay.drainAll()`.
- Realtime (ADR-031): STOMP `/ws`, token in CONNECT only. Subscriptions are
  deny-by-default; access is re-checked on EVERY outgoing message. Code on
  broker threads must clear `TenantContext` after access checks. Push only
  through `RealtimePublisher` (after commit, ids only).
- Realtime fan-out (ADR-032): more than one process (split roles or replicas)
  REQUIRES `nexus.realtime.fanout=redis`. Realtime is best-effort; the
  database is the truth.
- A test that starts an extra application instance passes its properties as
  COMMAND-LINE args (builder `.properties()` are lowest precedence) and
  asserts the datasource first - it once migrated a developer's local DB.
- Caching (ADR-033): only through `Caches`/`CacheAside` (never bare
  `@Cacheable`), only for data with an explicit invalidation point
  (`invalidateOnWrite` after EVERY write to it), never on write paths that
  need a lock. Project facts are cached (ADR-033). Organization
  membership+permissions are cached ONLY in read-only transactions - writes
  ask the database (ADR-034); any new membership write must call
  `membershipChanged`. Project memberships are never cached (V19 cascade).
- Rate limiting (ADR-035): implement `shared.application.ratelimit.RateLimiter`
  (atomic per key, injected `Clock`, bounded keys; a full table fails OPEN
  for new keys only). Idle = indistinguishable from a fresh key. Cleanup is
  bounded by time, never "every N calls" over an unbounded scan.
  Distributed (ADR-036): `nexus.rate-limit.store` follows `nexus.realtime.fanout`;
  Redis via ONE Lua script per decision (Redis `TIME`, one key per script,
  TTL = "indistinguishable from fresh"); Redis down = per-instance limits,
  never open, never closed. Per-user limit runs BEFORE idempotency (+15);
  the per-tenant one is charged only where access is GRANTED, never from the
  path (cross-tenant DoS). A 429 is transient: never stored for replay.
  `/auth/*` per-IP limits are sliding windows on the same store (ADR-037).
- Environments (ADR-038, `deployment` context): always resolved WITHIN the
  project in the path (foreign id = 404 `environment_not_found`); policy keys
  on `tier`, never on the name; never hard-deleted (deployments reference
  them). At most 50 per project, counted under the project row lock.
- Deployments (ADR-039): the state machine lives ONLY in `DeploymentTransitions`;
  a deployment changes ONLY through the repository's status-conditioned
  UPDATE (`transition`); the worker runs one step per delivery and does
  nothing if the deployment is no longer in the status the event names.
  Executors are idempotent per (deployment, step), return true/false for a
  definitive answer and THROW for "could not find out" (retried).
- Incidents (ADR-040): the workflow lives ONLY in `IncidentTransitions`; status
  changes are version-conditioned UPDATEs (access, then version, then
  workflow). INCIDENT-n comes from the `incident_counters` upsert, never
  max + 1. A rule opens at most ONE unresolved incident, decided under the
  rule's row lock. People resolve incidents - nothing auto-resolves.
- Teams (ADR-041): a team member row references the ORGANIZATION membership
  (ON DELETE CASCADE) - any new "member of X inside an organization" table must
  do the same, and lock the membership (`lockMembershipId`) when adding.
- Integration events carry ids, primitives and enum NAMES only - never a domain
  type of their context (R6: consumers in other contexts would depend on it).
  `LayeringArchitectureTest.CONTEXTS` must list EVERY context; a test fails
  when a context package is missing from it.
- Automations (ADR-042): triggers and actions are closed enums; a new action
  declares the triggers it `causes()` (the acyclicity test walks them). The
  consumer CLAIMS (automation, event) in `automation_runs` before acting, and
  checks preconditions with booleans (`lockActive`: locks the project, false if
  archived or missing), never caught exceptions. While an incident of the same automation
  and environment is unresolved, a new failure is a NOTE on it (ADR-075). Only the project
  row lock protects this (no unique index): keep it BEFORE the check, and on status changes.
- Operational writes (ADR-043) - deployments, environments, alert rules,
  automations, incidents opened from samples - go through
  `ProjectAccessService.lockForOperationalWrite` (or `...ForManaged...` when
  `project.manage` is needed): project row lock, membership `FOR SHARE`, then
  visibility re-checked UNDER the locks. A removal or demotion cannot land
  between the check and the commit.
- Executors: don't depend on Boot's `applicationTaskExecutor` (it disappears
  when any other `Executor` bean exists); give background work its own bean.
- Runtime roles (ADR-030): `nexus.runtime.roles` = api / worker / both. Any
  new background job must check `RuntimeRoles.worker()`; a worker-only
  instance serves health probes only.
- Cross-PROCESS consumers are `EventSubscription` beans fed by RabbitMQ
  (ADR-027): queue + retry + DLQ, manual ack, deduplicate on message-id. A
  consumer is local (outbox) OR remote (subscription), never both. Never
  call a consumer directly: `ProcessedEvents.consumeOnce` deduplicates by
  (consumer, eventId) in the consumer's own transaction (ADR-028). Broker
  failures are transient (never kill an outbox event); never let a broker
  wait unbounded (`channel-rpc-timeout`).
- Audit (ADR-024): every state-changing action publishes an integration event
  (`<context>.application.event`) and `AuditRecorder` maps it. New action =
  new event + mapping + test (`AuditCoverageArchitectureTest` fails on an
  unmapped event). Metadata: ids and enums ONLY - never user text
  or e-mails. `audit_events` is append-only (trigger); never write tests that
  UPDATE/DELETE it.
- AI (ADR-049): models only through `ai.application.service.ChatModel`;
  `nexus.ai.provider` = none (default) | ollama, anything else fails startup;
  a cloud provider needs its own ADR (tenant data leaves). Provider URL from
  config only. ONE deadline for the whole exchange + a byte cap while reading.
  Never log/trace/tag prompts, replies, tool arguments or results, and never
  put a provider's error body in an exception. The model never touches the DB:
  tools are read-only wrappers over application services called with the END
  USER's principal; tool calls are untrusted input; tenant text goes in TOOL
  messages, never the system prompt.
- Tenant metric history (ADR-052): ONLY in Mimir, one tenant per
  ORGANIZATION (`X-Scope-OrgID` from the server scope), series labelled
  `project_id`/`environment_id`, every query filtered by the scope's project.
  Never in the platform Prometheus (no tenant isolation; ADR-048 forbids ids as
  tags), never a Grafana datasource, never reachable except from Nexus. PromQL
  is built by the server from validated names and a closed window set. Writes
  after commit on `metricHistoryExecutor` (drop when full); reads hold no DB
  connection during the HTTP call; failures = `valuesAvailable: false`.
- Assistant (ADR-050): `POST /projects/{id}/assistant/questions`. The scope
  (org, project, caller) is fixed by the SERVER - no tool takes an id. Tools are
  the closed `AssistantTool` enum over each context's read model
  (`*SummaryQuery`/`*Digest`), which checks the caller's access with BOOLEANS
  and returns `empty()` (never caught exceptions). The model loop runs with NO
  transaction (`LongRunningEndpoints` skips the Idempotency-Key transaction);
  a new slow endpoint goes there too. New tool = enum entry + read model with
  its own access check + tests (scripted-model integration test).
- Invariants spanning several rows (e.g. "at least one OWNER") are checked
  under a row lock of the aggregate root (`lockById`, SELECT ... FOR UPDATE),
  and permissions are re-checked under that lock (ADR-013).
- Text search (ADR-053): PostgreSQL full-text, `simple` config, through an
  IMMUTABLE SQL function that PostgreSQL inlines into a `gin (project_id, ...)`
  partial index; ordering stays by time (keyset), the query text is part of
  the cursor fingerprint. EXPLAIN tests need realistic volume - on toy data
  the planner's choice proves nothing.
- Web client (ADR-057): `apps/web` is a BFF. Tokens live ONLY in httpOnly
  SameSite=Strict cookies; pages are Server Components calling the API through
  the GENERATED client (`npm run gen:api` after any contract change - CI checks
  it); mutations are Server Actions. No generic proxy route: the API origin
  comes from `NEXUS_API_URL` only. Refresh happens in `proxy.ts`, single-flight
  (`RefreshCoordinator`) - never call `/auth/refresh` anywhere else. 409
  `version_conflict` = reload + show both + let the user re-apply; never retry
  silently. `server.mjs` owns `X-Forwarded-For` (Next passes the client's
  through). Read `node_modules/next/dist/docs` before Next.js code (AGENTS.md).
  Realtime (ADR-058): browser `EventSource` -> `/events/projects/{id}` -> ONE
  server-side STOMP session with the caller's token; forward only
  `sanitizeActivity` output (ids); end the stream before `exp` so the browser
  reconnects through `proxy.ts`. Never auto-refresh a page with an open editor:
  announce the change. Comments and labels never refresh the issue page, and neither does the
  theme switch. A comment edit sends the version it STARTED from, never a live one. The editor restarts only for a new version (ADR-068). User values reach an inline
  style only through `safeColor`. Creating = `sendDraft` with an Idempotency-Key;
  CHANGING = `change` WITHOUT one, or an old answer is replayed (ADR-073). A slow call is a Route
  Handler, not a Server Action, with its own Origin check and a body cap while reading.
  A background poll must never renew the session (ADR-070): `proxy.ts` skips only `/notifications/count` and `/issues/{id}/comments`: Route Handlers that never write cookies. A refresh
  must keep a new comment past the loaded pages (`reconcile`).
- Import and repository link (ADR-074): the browser reads files and the API accepts ONE format.
  External ids are unique per (project, source), read and written under the project row lock;
  look them up only inside the project in the path. An import publishes `IssueImported`, NEVER
  `IssueCreated` (one notification per member per issue). `dryRun` is required. Never match people
  to accounts. Anything left out or guessed goes in the preview's notes. An exported part is marked (`part`) and must never pass for the whole project. `RepositoryUrl` and
  `cloneCommands` are allowlists (people paste the commands into a terminal): change both together.
  Nexus never opens the address; connecting to another platform needs its own ADR. OpenAPI
  schemas use simple class names: two records called `Item` silently become one.
- Glass and motion (ADR-076, `glass.css`): glass ONLY on floating elements, content stays solid.
  Animations run once, change only opacity/transform, and fill `backwards` only: a leftover
  transform puts menus under the content. A new one goes inside the reduced-motion block; new glass
  also goes in the reduced-transparency block. A theme value goes in all THREE theme blocks.
- AI security (ADR-055): `docs/security/ai-security-tests.md` maps every AI
  threat to the test that proves its control; `AiSecurityCatalogTest` fails on a
  stale reference or an uncatalogued attack in `AiSecurityIntegrationTest`. In
  tests the model is SCRIPTED as an attacker - assert the server, never the
  model. New AI feature = catalogue rows + attacks. Clients render assistant
  answers as plain text and never fetch URLs from them.
- Retrieval / RAG (ADR-054): vectors in Postgres (pgvector, `issue_embeddings`),
  tenant columns written from the issue's project, never from an event. The model
  is NEVER called inside a transaction: the outbox consumer only marks a row
  pending; `IssueIndexer` (worker, own thread) claims with a lease, reads the
  CURRENT text, embeds, and stores only `WHERE revision = claimed`. Search is
  EXACT inside the scope's organization+project (no ANN index: it filters by
  tenant after the search), filters on `model`, and every hit is re-read with the
  caller's access (`IssueSummaryQuery.byIds`). New indexed type = new rows +
  its own re-check + tenant test on BOTH layers (SQL filter, re-check).
- Reads across projects (ADR-069): the project ids come ONLY from `VisibleProjectsQuery`
  (never repeat the ADR-014 rule in SQL), and an assignment is never proof of access. A total
  is a leak too: test it with a private project. Past `MAX_PROJECTS`, return
  `complete: false`. The overview repositories check no access themselves. A paged list reads
  the visible projects again on EVERY page: a cursor is never proof of access (ADR-075).
- Listings: keyset pagination only (ADR-012) via `Pagination` + `KeysetJpql` +
  `PageResponse`; every sort needs a composite `(owner, ts, id)` index and an
  EXPLAIN assertion like `ListingIntegrationTest`. Never OFFSET.
- String case conversion: always `Locale.ROOT` (checked by `LocaleArchitectureTest`, method
  references included).
- User text (comments, descriptions) is stored verbatim and returned as
  plain text; the API never renders HTML - clients escape (ADR-016).
- Set-like relations (labels on issues) use idempotent writes
  (`ON CONFLICT DO NOTHING`), not versions.
- Schema is owned by Flyway (`db/migration`, next: `V39__`). Hibernate is
  `ddl-auto: validate`. Never edit an applied migration; add a new one.
  Zero downtime (ADR-060, docs/operations/migrations.md): release N-1 must run on
  schema N - expand/contract, never rename/retype/drop in place; indexes on
  existing tables `CONCURRENTLY` (alone in the file); constraints `NOT VALID` +
  `VALIDATE`. `MigrationSafetyTest` lints every migration after V30; an exception
  is an in-file `-- migration-safety: allow <rule> -- <reason>`. Flyway runs with
  `lock_timeout` on its OWN connections (never the app pool).
  A test that migrates its own schema uses `support.TestFlyway`: Flyway's default lock hangs
  forever on `CONCURRENTLY`. Never run `SET search_path` on a pooled connection: it goes back to
  the pool that way.
  Every table: constraints, FKs, indexes, `version` where concurrently edited.
- API contract (ADR-051): `docs/api/openapi.json` is checked in CI against the
  generated spec. Any API change: bump `nexus.api.version` (MAJOR if an
  operation disappears), regenerate with `NEXUS_OPENAPI_WRITE=true`, review
  the diff. A handler answering 201/202/204 declares
  `@ApiResponse(responseCode = ...)` (`DocumentedStatusesTest`). `/v3/api-docs`
  is off by default and never public.
- Errors, three layers, bodies always via `shared.interfaces.rest.ProblemResponse`:
  1. `FrameworkExceptionHandler` (`HIGHEST_PRECEDENCE`): Spring MVC exceptions
     -> 400/404/405/406/415, plus bean validation (`validation_failed`). No
     catch-all.
  2. Module advice per controller (`HIGHEST_PRECEDENCE + 10`, scoped via
     `assignableTypes`): domain exceptions only. Must run AFTER layer 1:
     Spring also matches handlers on an exception's CAUSE.
  3. `GlobalExceptionHandler` (`LOWEST_PRECEDENCE`): `DomainValidationException`
     -> 400 `invalid_request`, everything else -> generic 500.
  Never put a framework/library `ex.getMessage()` in a response body.
  Error contract (ADR-010): stable `error` code + English `message`;
  validation adds `fieldErrors: [{field, code, message}]` sorted. Clients key
  on codes, never on prose.
- Validation of client input throws `shared.domain.DomainValidationException`
  with a user-facing message (no echo of the raw input). Internal
  preconditions (null ids...) throw `IllegalArgumentException` -> 500. Never
  add an `@ExceptionHandler` for a broad JDK type (ROADMAP 1.6).

## Security conventions (do not weaken)

- Tenant (ADR-022): never from the client (no header/claim). It is the
  organization of the addressed resource, entered via `TenantContext` by
  `OrganizationAccessService` only when access is GRANTED; one per request.
  Request-scoped state (principal, tenant, MDC) is cleared in
  `JwtAuthenticationFilter`'s finally - keep new thread-locals there too.
- Who/which tenant/which event a unit of work is about goes through
  `RequestContextTags` ONLY (ADR-044): it writes the MDC AND the current span
  together. Ids only, never e-mails or names. Event deliveries run inside
  `EventDeliveryObservation` (one span + timer per event).
- Asynchronous hops carry the trace as a W3C traceparent (ADR-045): written with
  the outbox row, sent as the AMQP `traceparent` header, resumed with
  `TraceParents.resume` around the delivery. A new async hop must do the same.
  Telemetry exports only with the `otel` profile (docs/operations/observability.md).
- `POST /integrations/alertmanager` is public in the JWT sense (ADR-047): its credential is
  `Authorization: NexusWebhook <token>` - NEVER `Bearer` (the JWT filter owns that scheme) -
  compared in constant time; 404 when no token is configured. Platform alerts open
  incidents in the configured operations project, never in a customer tenant.
- Business metrics (ADR-048) come for free from integration events
  (`nexus.business.events{type}`, after commit) and error bodies
  (`nexus.api.errors{status,code}`, via `ProblemResponse`). Never add an id,
  tenant or user as a metric tag; error codes must match `[a-z_]{1,40}`.
- Access denial for a resource the caller can't see = **404**, same
  exception and body as "doesn't exist" (no tenant existence leak).
- Can see it but the role may not do it = **403 `forbidden`** (ADR-013).
- Content WRITES use `IssueAccessService.getForWrite` /
  `ProjectAccessService.requireWritable` (archived project -> 409, ADR-017);
  reads use `getForMember`. Trashed issues are invisible (404). Nothing is
  hard-deleted through the API.
- Projects can be PRIVATE (ADR-014): every project/issue access goes through
  `ProjectAccessService.getForMember` - never load a project or issue for a
  caller without it. Events consumed by OTHER contexts live in
  `<context>.application.event` (integration events), never `domain.event`.
  Organization-scoped writes call `OrganizationAccessService.requirePermission`
  (membership check first, then permission); reads use `getForMember`.
- JWTs carry only sub/iss/aud/jti/iat/exp - never personal data; HS256
  pinned (ADR-009). Need email/name? Load the user.
- External IdP tokens (ADR-021): routed by `alg` in `DelegatingTokenValidator`;
  each branch pins its algorithm and key type. People are keyed by
  (issuer, subject); NEVER link an external identity to an existing local
  account by e-mail alone (takeover).
- Refresh tokens (ADR-020): rotate on every use; reuse of a rotated token
  revokes the whole family - EXCEPT within `REUSE_GRACE` (10 s) of its rotation,
  live family, at most `MAX_SUCCESSORS` (8): several BFF replicas refresh the same
  session (another pair, same family). Never widen the window or the bound casually; anything that changes credentials or disables
  the account calls `RefreshTokens.revokeAll`. Failures inside the refresh
  transaction are RETURNED (revocations must commit), thrown only after.
- Data stores (ADR-072): `DataStoreTransportGuard` refuses to start without verified TLS and a
  password for PostgreSQL and Redis, BEFORE any bean exists. A new way to configure either one
  must be added to it. Never use `sslmode=require`. A new Redis connection copies the shared
  one's SSL options. `NEXUS_ALLOW_UNPROTECTED_DATA_STORES` is for local stacks and labs only.
- Cleanup of security state (ADR-071): delete a row only when it can no longer change an answer.
  Refresh tokens go by `family_expires_at`, NEVER `expires_at` (an expired, rotated token still
  reveals theft). Throttles go only after their window. The one-day `MARGIN` is never a setting.
  Every scheduled job shares ONE thread with the outbox relay: limit its work per run.
- Login failures are one exception/one message (no user enumeration), and
  every login path does exactly one BCrypt comparison (timing, ROADMAP 1.4) -
  except throttled attempts (429, ADR-023), which do none, for known and
  unknown e-mails alike. Throttles key on the e-mail AS TYPED, never on
  whether an account exists. Client IP = `getRemoteAddr()` only - never parse `X-Forwarded-For`; Tomcat
  rewrites it ONLY for peers in `NEXUS_TRUSTED_PROXIES` (empty by default; forward
  headers pinned to `none` so platform auto-detection cannot trust all private ranges,
  ADR-056).
- Passwords go through `PlainPassword` (ADR-007): NFC always; policy only at
  registration; never log or `toString()` a raw password.
- Register/create endpoints may return 409 on duplicates (accepted tradeoff,
  documented in the exceptions' Javadoc).
- Deny-by-default (ADR-005): `JwtAuthenticationFilter` 401s every request
  not in `shared.security.PublicEndpoints`, and 400s non-canonical paths.
  Making an endpoint public = add it to `PublicEndpoints` AND to the pinned
  set in `DenyByDefaultIntegrationTest`, and call it out in the PR.
- Every protected controller method still calls
  `CurrentPrincipalHolder.require()` FIRST (defence in depth, and how it gets
  the principal).
- Actuator: only `health` is exposed/public. Don't expose more on the public
  port.
- Every new tenant-owned resource needs an explicit tenant-escape test: a
  user with a valid token who belongs to a DIFFERENT real organization.
  Follow `shared.TenantIsolationIntegrationTest`: the response must be
  byte-identical (minus timestamp) to the nonexistent-id one, a rejected write
  must leave the DB untouched, and writes must also be tried with WRONG
  inputs (e.g. stale version) - error paths can run before the tenant check.
  ALSO try the other tenant's id under the caller's OWN scope
  (`/organizations/{mine}/teams/{theirs}`): with the other tenant's scope in the
  path the access check fails first and never exercises the child filter
  (ADR-041, found by mutation testing).

- Threat model (`docs/security/threat-model.md`): a new kind of boundary (store, async hop,
  external system) adds its threats there, each with its test, or a residual risk.
  `TenantRouteSweepIntegrationTest` attacks every id-taking operation in `openapi.json`: a new id
  or body goes into its fixture, and `NOT_404` needs a reason. Identical answers are not enough for
  an id in a body: it must also be REFUSED (4xx). Resource-specific tenant tests are still required.

- Supply chain (ADR-059): gitleaks scans the WHOLE history in CI; a reviewed false
  positive goes into `.gitleaksignore` as ONE fingerprint - never allowlist a path
  or a rule. The image is Trivy-scanned on every run (fixable HIGH/CRITICAL gate).
  Scanners run as containers pinned by DIGEST, never third-party actions; base
  images are pinned by digest (Dependabot refreshes them).
- Images (ADR-061, docs/operations/images.md): every image goes through
  `.github/actions/scan-image`; `publish` pushes the SCANNED bytes (never rebuilds),
  runs on push to develop/main only, executes no commit code, and is the ONLY job with
  `packages: write` (workflow default `contents: read`). Deploy by DIGEST from
  `release.json`, never by tag; no `latest`. The web image runs `server.mjs` on the
  standalone bundle with the build-time config - Next's `server.js` is deleted (it
  would skip the X-Forwarded-For fix).
- Load tests (ADR-063, `tests/load`, reports in `docs/performance/`):
  - **Never quote a number without its environment block,** and never compare runs whose
    blocks differ.
  - **Measure one api pod at its k8s limits,** with k6 on its own cpuset on the same Docker
    network, and report the hold phase only.
  - **Profile (`--jfr`) in a SEPARATE run:** its overhead roughly halved throughput.
  - **A tuning claim (13.2) = a before/after pair of runs on the same lab.** Run each side
    twice: past the knee, two runs of the same image differed by 2x.
- Tuning (ADR-064):
  - **Redis scripts are built from TEXT read once** (`RedisScript.of(String)`), never from a
    `Resource`: inside the jar it threw an exception on every execution.
  - **Every `RedisMessageListenerContainer` sets `PubSubListenerExecutors.bounded`:** the
    default executor is a thread per message.
  - **JDBC observation is `jdbc.includes: QUERY`.**
  - **No virtual threads, no GC change, no pool resize without a new pair of runs:** virtual
    threads failed 85 % at 5,000 VUs (no concurrency limit in front of the pool).
  - **A new Hibernate/driver logger that prints SQL errors is turned OFF:** the driver's detail
    carries the duplicate VALUE (an e-mail).
- Chaos (ADR-065, `tests/chaos`, reports in `docs/chaos/`):
  - **Detection is judged ONLY by the repository's alert rules**, never by rules written for the
    lab.
  - **A dependency outage is tested HUNG as well as dead** (`tc netem loss 100%`): a hung one is
    worse.
  - **"Recovered" means back to the steady level, never "exactly zero":** traffic keeps running.
  - **A resilience fix (13.4) is proved by a before/after pair of chaos runs.**
- Resilience (ADR-066):
  - **A best-effort Redis PUBLISH goes through `BestEffortRedisPublisher`:** bounded hand-off,
    breaker and drop counter. Never `convertAndSend` on a committing thread: `afterCommit` still
    holds the pooled connection.
  - **Rate limiters use their own 250 ms connection** (`RateLimitRedis`), never the shared 2 s
    one, and never a second `RedisConnectionFactory` bean: Boot's would back off.
  - **A transient DB failure is 503 everywhere,** decided by `DatabaseFailures.isUnavailable`
    (SQLSTATE 08/53/57P/58), never a 500.
  - **Subscription retries back off exponentially with jitter,** one queue per delay
    (`<queue>.retry.<ms>ms`). Never change an existing queue's TTL: declare a new queue
    (expand/contract).
  - **A dependency outage is logged once** (`OutageLog`: WARN at the start, INFO at the end),
    never per operation.
  - **`nexus.outbox.lag` and `nexus.outbox.dead` run on every role:** an alert about the worker
    must not depend on it. Dead events are not lag, so they have their own alert. Close one by
    replaying or DISMISSING it (V32), never by deleting it or setting `published_at`. Dismissal
    reasons are a closed list, never free text.
  - **Every alert has a runbook section** (`docs/operations/runbooks.md`, checked by
    `AlertRunbooksTest`). Say which commands were tested. A chaos post-mortem in
    `docs/incidents/` must say that it was an exercise.
  - **The Ingress keeps `proxy-connect-timeout: "1"`** (`policy.py`).
- Kubernetes (ADR-062, infrastructure/kubernetes): change the manifests only together with
  `test/policy.py` + `test/kind-e2e.sh` (CI "Kubernetes (kind)"). The namespace enforces Pod
  Security RESTRICTED (numeric image users, read-only root fs, no SA token); NetworkPolicy is
  deny-by-default and is what makes `NEXUS_TRUSTED_PROXIES` = pod network safe - never open
  the api to other pods without revisiting XFF trust. No `replicas` on HPA-managed
  Deployments. Secrets never in git (`nexus-secrets` out of band). Liveness never checks the DB.

## Testing conventions

- Always `./mvnw clean ...` when verifying: the IDE's Java extension writes
  `.class` files into `target/` and Maven's incremental build then skips
  compilation (false "it compiles" - ADR-011).
- Jackson 3 everywhere: `tools.jackson.databind.*` (`asString()`, not
  `asText()`). `@AutoConfigureMockMvc` is in
  `org.springframework.boot.webmvc.test.autoconfigure`.

- Integration tests run with relaxed auth limits
  (`src/test/resources/application.properties`); a test that needs the real
  ones sets them in its own `@DynamicPropertySource` - never in the base class
  (subclasses cannot override it there).
- Unit tests: Mockito, no Spring. Integration tests extend
  `support.AbstractPostgresIntegrationTest` (Testcontainers Postgres,
  `@Tag("integration")` inherited). No H2.
- CI: unit job `-Dgroups=!integration`, integration job `-Dgroups=integration`.

## Definition of Done (docs/architecture/definition-of-done.md)

Code, unit + integration tests, API docs, logging, metrics, tracing,
security, error handling, migration, docs/ADR, CI green, performance
consideration. Consciously check or consciously reject each box.

## Commands

```bash
docker compose up -d                       # infra: postgres, redis, mailpit (:8025), keycloak (:8180), rabbitmq (:15672)
docker compose --profile app up -d         # + api and worker from the same image (needs NEXUS_JWT_SECRET)
bash scripts/bootstrap.sh                  # one-time: generate maven-wrapper.jar
cd apps/api && ./mvnw verify               # all tests (needs Docker)
cd apps/web && npm ci && npm test && npm run build   # web client (ADR-057); see apps/web/README.md
cd apps/api && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev   # dev JWT secret needs dev/test
# No profile or any other (docker, prod...) REQUIRES NEXUS_JWT_SECRET (ADR-009)
```

## Commit style

Conventional Commits (`feat(issue): ...`), branches `feature/*`, `fix/*`
off `develop`. See CONTRIBUTING.md.

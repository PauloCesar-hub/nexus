# Architecture decision records

Every important decision has a record: its context, the decision, the alternatives rejected and
how it was verified. A later change is added to its record as an amendment, or gets a new record.
Start a new one from [ADR-001](ADR-001-modular-monolith.md). `AdrIndexTest` fails if a record is
missing from this list.

**Start with these:** 001 (modular monolith), 022 (tenants), 025 (outbox), 028 (idempotency),
043 (locks on operational writes), 049 (AI security) and 066 (resilience).

| ADR | Decision |
|---|---|
| [001](ADR-001-modular-monolith.md) | Why Modular Monolith? |
| [002](ADR-002-optimistic-locking-conditional-update.md) | Optimistic locking via version-conditioned UPDATE |
| [003](ADR-003-spring-boot-3-5.md) | Upgrade Spring Boot 3.3.5 -> 3.5.16 (not 4.x yet) |
| [004](ADR-004-vulnerability-suppression-policy.md) | Dependency vulnerability policy: patch first, suppress narrowly, expire always |
| [005](ADR-005-deny-by-default-authentication.md) | Deny-by-default authentication via an allowlist in the JWT filter |
| [006](ADR-006-no-dependency-without-a-code-path.md) | No runtime dependency without a code path (Redis removed until first use) |
| [007](ADR-007-password-policy.md) | Password policy: NFC, 72-byte limit, no emoji or invisible characters |
| [008](ADR-008-domain-event-listeners-after-commit.md) | Domain event listeners run after commit, enforced by architecture tests |
| [009](ADR-009-jwt-hygiene.md) | JWT hygiene: pinned HS256, iss/aud/jti, no personal data, guarded dev secret |
| [010](ADR-010-validation-error-contract.md) | Validation error contract: stable codes, English text, deterministic list |
| [011](ADR-011-spring-boot-4-2.md) | Migrate to Spring Boot 4.2 |
| [012](ADR-012-keyset-pagination.md) | Listings use keyset (cursor) pagination |
| [013](ADR-013-organization-rbac.md) | Organization RBAC: explicit application-layer guard, DB-seeded matrix |
| [014](ADR-014-project-visibility.md) | Per-project visibility (ORGANIZATION / PRIVATE) |
| [015](ADR-015-issue-workflow-and-editing.md) | Issue workflow, editing and single assignee |
| [016](ADR-016-comments-and-labels.md) | Comments and labels |
| [017](ADR-017-archive-and-trash.md) | Archive projects, trash issues: nothing a normal API call does is irreversible |
| [018](ADR-018-issue-keys.md) | Human issue keys: per-project counter in the same transaction |
| [019](ADR-019-account-tokens-and-mail.md) | Account lifecycle: single-use hashed tokens, mail after commit |
| [020](ADR-020-refresh-tokens.md) | Refresh tokens: opaque, rotated, families revoked on reuse |
| [021](ADR-021-oidc-resource-server.md) | OIDC: Nexus is a Resource Server, not an Authorization Server |
| [022](ADR-022-tenant-context.md) | Tenant context: the organization of the addressed resource |
| [023](ADR-023-auth-rate-limits.md) | Login throttling, per-IP auth limits and mail cooldown |
| [024](ADR-024-audit-trail.md) | Audit trail: written in the business transaction, append-only, read per tenant |
| [025](ADR-025-transactional-outbox.md) | Transactional outbox with a polling relay |
| [026](ADR-026-java-25.md) | Java 25 (LTS) |
| [027](ADR-027-rabbitmq-transport.md) | RabbitMQ as the event transport, fed by the outbox |
| [028](ADR-028-idempotency.md) | Idempotency: processed events for consumers, Idempotency-Key for HTTP |
| [029](ADR-029-notifications.md) | In-app notifications, the first broker consumer |
| [030](ADR-030-runtime-roles.md) | One artifact, two runtime roles: api and worker |
| [031](ADR-031-websocket-gateway.md) | Realtime gateway: STOMP over WebSocket, authenticated in CONNECT |
| [032](ADR-032-realtime-fanout.md) | Realtime fan-out across instances with Redis Pub/Sub |
| [033](ADR-033-cache-aside.md) | Cache-aside for project facts: stampede-safe, invalidated on write |
| [034](ADR-034-authorization-cache.md) | Cached authorization lookups: reads may lag, writes never do |
| [035](ADR-035-rate-limiting-algorithms.md) | Rate limiting algorithms: three in memory, one contract |
| [036](ADR-036-distributed-rate-limits.md) | Distributed rate limits: Redis + Lua, per user and per tenant |
| [037](ADR-037-auth-limits-on-the-distributed-store.md) | Auth limits: sliding windows on the distributed store |
| [038](ADR-038-environments.md) | Environments: per-project deployment targets |
| [039](ADR-039-deployment-engine.md) | Deployment engine: one step per event, decided from current state |
| [040](ADR-040-incident-management.md) | Incident management: INCIDENT-n, a strict workflow, rules that open incidents |
| [041](ADR-041-teams.md) | Teams: named groups of organization members |
| [042](ADR-042-automations.md) | Automations: event-triggered rules with a closed set of actions |
| [043](ADR-043-operational-write-locks.md) | Operational writes re-check access under locks |
| [044](ADR-044-request-context-in-logs-and-traces.md) | Request context in logs AND traces, one span per event |
| [045](ADR-045-trace-propagation-and-observability-stack.md) | One trace from HTTP to the worker; the local observability stack |
| [046](ADR-046-dashboards.md) | Dashboards as code, every query proven against live data |
| [047](ADR-047-alerts-to-incidents.md) | Prometheus alerts open incidents through an Alertmanager webhook |
| [048](ADR-048-business-metrics.md) | Business metrics from integration events and error codes |
| [049](ADR-049-ai-provider-and-security-model.md) | AI: a provider port of our own, local first, and the security model for Phase 10 |
| [050](ADR-050-assistant-tools.md) | The assistant: read-only tools over application services, with the end user's access |
| [051](ADR-051-openapi-contract.md) | A versioned OpenAPI contract, checked in CI |
| [052](ADR-052-tenant-metric-history.md) | Tenant metric history in Grafana Mimir, one tenant per organization |
| [053](ADR-053-issue-text-search.md) | Full-text issue search in PostgreSQL, before RAG |
| [054](ADR-054-tenant-retrieval.md) | Retrieval (RAG) over issues, partitioned by tenant, in PostgreSQL |
| [055](ADR-055-ai-security-suite.md) | The AI security suite: a hostile scripted model, a catalogue that cannot rot |
| [056](ADR-056-client-address-behind-trusted-proxies.md) | The client address behind trusted proxies |
| [057](ADR-057-web-bff.md) | The web client is a backend-for-frontend; tokens never reach the browser |
| [058](ADR-058-web-realtime-bridge.md) | Realtime in the web client: an SSE bridge, the token stays on the server |
| [059](ADR-059-supply-chain-scanning.md) | Supply-chain scanning: secrets in history, images, pinned tools, Dependabot |
| [060](ADR-060-zero-downtime-migrations.md) | Zero-downtime migrations: expand/contract, a linter, fail-fast locks |
| [061](ADR-061-image-publishing.md) | Image publishing: scanned bytes to GHCR, pinned by digest |
| [062](ADR-062-kubernetes.md) | Kubernetes: restricted pods, deny-by-default network, tested on kind |
| [063](ADR-063-load-testing.md) | Load testing: k6 against one pod's limits, in an isolated lab |
| [064](ADR-064-tuning-from-load-findings.md) | Tuning from the load findings: fix the hot spots, keep the defaults that measured best |
| [065](ADR-065-chaos-lab.md) | Chaos lab: faults against a Kubernetes-shaped lab, judged by the real alert rules |
| [066](ADR-066-resilience-from-chaos-findings.md) | Resilience from the chaos findings: short timeouts, hand-offs, backoff, one log per outage |
| [068](ADR-068-web-design.md) | The web client gets a real design, still in React, with no UI library |
| [069](ADR-069-organization-overviews.md) | Organization overviews: one source of visibility, one read per context |
| [070](ADR-070-web-notifications.md) | Notifications in the web client: a background count that never renews the session |
| [071](ADR-071-expired-credential-cleanup.md) | Expired credentials are deleted only when they can no longer change an answer |
| [072](ADR-072-protected-data-stores.md) | PostgreSQL and Redis need verified TLS and a password, or Nexus does not start |
| [073](ADR-073-web-management.md) | The web client covers the rest of the API: changes act on the current state |
| [074](ADR-074-import-export-and-repository-link.md) | Moving projects between platforms: files, not connections |
| [075](ADR-075-large-organizations.md) | Large organizations: search, one incident list, and repeated failures as notes |
| [076](ADR-076-glass-and-motion.md) | Glass for what floats, solid content, and motion that answers an action |

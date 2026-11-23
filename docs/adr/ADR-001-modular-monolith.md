# ADR-001 — Why Modular Monolith?

**Status:** Accepted
**Date:** 2026-09-11

## Context

Nexus's long-term ambition includes distributed patterns most engineers
associate with microservices: independent deployability, per-context
scaling, polyglot persistence, service meshes. It would be tempting — and
resume-shaped — to start by carving out `gateway`, `auth-service`,
`project-service`, `issue-service`, `notification-service`, `ai-service`,
`deployment-service`, and `analytics-service` on day one.

We are not doing that.

## Decision

Nexus starts as a **single deployable Spring Boot application** — a modular
monolith — with clear internal module boundaries per bounded context
(`identity`, `organization`, `project`, `issue`, ...). Each module is
internally structured as:

```
<context>/
├── domain/          (model, valueobject, event, repository — interfaces only)
├── application/     (command, query, service — use cases)
├── infrastructure/  (persistence, security, messaging — concrete adapters)
└── interfaces/      (rest, websocket — entry points)
```

Modules communicate through explicit application-layer interfaces, not
direct repository or entity access across boundaries. This is what makes a
later extraction (if and when justified) a refactor instead of a rewrite.

The evolution path, only pursued when a real constraint demands it — not
because a pattern is fashionable:

```
Modular Monolith → Event-driven → Workers → Selective extraction → Distributed
```

## Rationale

1. **Premature distribution multiplies accidental complexity before there is
   any essential complexity to justify it.** Network partitions, distributed
   transactions, service discovery, and eventual consistency are real costs.
   Paying them before a single bounded context has proven it needs its own
   scaling profile, deployment cadence, or team ownership is paying for a
   problem we don't have yet.
2. **A monolith with weak internal boundaries is worse than either extreme.**
   The point of this ADR is not "avoid microservices forever" — it's
   "enforce boundaries now, in the cheapest place to enforce them," so that
   if/when extraction happens, the seams already exist.
3. **The single most valuable thing this project can teach is judgment about
   *when not* to reach for a distributed architecture** — not just how to
   operate one once it exists.
4. **Operational simplicity in Sprint 0.** One deployable, one database, one
   CI pipeline. This lets Sprint 0 focus on getting the fundamentals right —
   migrations, observability, testing discipline — instead of debugging
   cross-service networking on day one.

## Consequences

- All bounded contexts share one PostgreSQL database (with per-context table
  ownership respected at the application layer) until a context has a
  concrete, measured reason to diverge (different consistency model,
  independent scaling, different team, different data residency
  requirement).
- Cross-context communication inside the monolith happens through
  application services / domain events (in-process), not HTTP — this keeps
  the door open to later swap the transport for messaging without touching
  domain logic.
- We accept that this ADR will likely be revisited. When a context is
  extracted, it gets its own ADR explaining *why that context, why now* —
  see the extraction criteria to be defined once the first real candidate
  emerges (likely `Deployment` or `AI`, given their different scaling and
  failure-isolation needs — see project brief sections 19 and 23).

## Alternatives considered

- **Microservices from day one** — rejected per the rationale above.
- **Single-package "big ball of mud"** — rejected: without enforced module
  boundaries, there's no meaningful difference between this and
  microservices-without-the-network, except we'd have neither the
  simplicity of a monolith's shared transactions nor the isolation of real
  services.

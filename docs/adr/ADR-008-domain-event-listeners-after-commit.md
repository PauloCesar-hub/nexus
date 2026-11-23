# ADR-008 - Domain event listeners run after commit, enforced by architecture tests

**Status:** Accepted
**Date:** 2026-11-23

## Context

Services publish domain events (`UserRegistered`, `OrganizationCreated`,
`IssueStatusChanged`, ...) with `ApplicationEventPublisher.publishEvent`
inside their `@Transactional` method. Nobody listens yet, so nothing is
broken today - the risk is the first listener someone writes (ROADMAP 1.7).

Measured with throwaway listeners against the real app:

| Listener | Side effect throws | Client sees | Business write |
|---|---|---|---|
| `@EventListener` | yes | **500** | **rolled back** - user never stored |
| `@TransactionalEventListener` (AFTER_COMMIT) | yes | 201 | committed; exception logged at ERROR, side effect **lost** |

## Decision

1. Domain events (types in any `..domain.event..` package) may only be
   consumed by `@TransactionalEventListener` with phase `AFTER_COMMIT`.
2. Enforced by ArchUnit (test scope) in `EventListenerArchitectureTest`;
   `EventListenerRulesSelfTest` proves the rules fire on wrong code
   (plain listener, `@EventListener(classes = ...)`, `BEFORE_COMMIT`).
3. Not duplicated: Spring 6.1+ already rejects at startup a transactional
   listener that is `@Transactional` without `REQUIRES_NEW`/`NOT_SUPPORTED`
   (verified in the 6.2.19 bytecode of
   `RestrictedTransactionalEventListenerFactory`).

## Known gaps (until the Phase 5 outbox)

- **Lost side effects.** AFTER_COMMIT failures are only logged. A crash
  between commit and listener also loses the event. Acceptable while no
  listener exists; the transactional outbox (Phase 5) fixes both.
- **Indirect writes.** An AFTER_COMMIT listener that calls another
  `@Transactional` (REQUIRED) service joins the already-committed
  transaction: its writes are silently discarded. Not statically
  detectable; listeners that write must call services with `REQUIRES_NEW`.
- **Generic listeners** (`@EventListener` on `Object` / `ApplicationEvent`)
  are not caught by the rule. Don't write them for domain events.

## Consequences

- A listener can no longer roll back a business write by failing.
- ArchUnit is now available for other architecture rules from CLAUDE.md
  (next: ROADMAP 1.8 layering).
- `AfterCommitListenerFailureIntegrationTest` pins Spring's current
  "log and swallow" behaviour; if a Spring upgrade changes it, we find out.

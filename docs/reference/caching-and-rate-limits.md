# Caching and rate limiting

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## Caching and rate limiting

### Cache-aside

Only two things are cached, each with an explicit invalidation point (ADR-033).
`Caches` creates every cache; `CacheAside` does get/load/put with a TTL, a
negative TTL and a maximum size; `invalidateOnWrite` is called after **every**
write to the cached data.

| Cache | Contents | TTL / negative | Max | Invalidation |
|---|---|---|---|---|
| `project-facts` | project key, visibility, archived flag, organization | 30 s / 5 s | 50 000 | every project write |
| `org-membership` | membership plus permission codes | 10 s / 2 s | 100 000 | `membershipChanged` on every membership write |

```mermaid
flowchart LR
    read["read path"] --> hit{"in cache?"}
    hit -->|yes| fast["return"]
    hit -->|no| db[("PostgreSQL")]
    db --> put["put + TTL"]
    write["write path"] --> inv["invalidateOnWrite"]
    inv --> local["local eviction"]
    inv --> bus{"nexus.cache.invalidation"}
    bus -->|local| done[["this instance"]]
    bus -->|redis| all["every instance"]
```

- Organization membership is cached **only in read-only transactions**. A write
  asks the database (ADR-034). Project memberships are never cached: they are
  project-scoped and the `V19` cascade makes stale grants a security problem.
- With more than one instance, invalidation must travel
  (`nexus.cache.invalidation=redis`); otherwise each instance may serve stale
  facts for up to the TTL. `nexus.cache.enabled=false` turns every cache into a
  pass-through, which is how the difference is measured.
- Never a bare `@Cacheable`; never a cache on a write path that needs a lock.

### Rate limits

Four independent layers (ADR-023/035/036/037):

```mermaid
flowchart TD
    req["incoming request"] --> auth{"path is /auth/*?"}
    auth -->|yes| ip["per-IP sliding window<br/>on the shared store"]
    auth -->|no| jwt["JWT validation"]
    ip --> jwt
    jwt --> user["per-user token bucket<br/>200 capacity, 50/s"]
    user --> ctl["controller → access check"]
    ctl -->|"access GRANTED"| tenant["per-tenant token bucket<br/>2000 capacity, 500/s"]
    tenant --> work["do the work"]
    ctl -->|"denied"| deny["404 / 403 — tenant budget not charged"]
```

| Layer | Algorithm | Limit | Key | Store |
|---|---|---|---|---|
| Login throttle | fixed window | 5 attempts / 15 min | e-mail **as typed** | PostgreSQL |
| Auth per-IP | sliding window | login 30/min · register 10/h · forgot 5/15 min · reset 20/15 min · verify 20/15 min · refresh 60/min | client address | rate-limit store |
| Per-user | token bucket | 200 tokens, refill 50/s | principal id | rate-limit store |
| Per-tenant | token bucket | 2000 tokens, refill 500/s | organization id | rate-limit store |

- **The tenant budget is charged only where access is granted**, never from the
  path. Charging before the check would let anyone burn another organization's
  budget with foreign ids (cross-tenant DoS).
- The per-user limit runs **before** idempotency (`+15` vs `+20`), so a refused
  request never opens a transaction or reserves a key.
- Redis implements each decision as **one Lua script** (atomic), using Redis
  `TIME` so all instances share a clock; one key per script, TTL set to
  "indistinguishable from a fresh key".
- A full table **fails open for new keys only** (bounded memory), and cleanup is
  bounded by time, never "every N calls" over an unbounded scan.
- **Redis down = per-instance limits** — never open, never closed. With N
  instances each grants the full budget; that is the documented degradation.
- A `429` is transient: it carries `Retry-After` and is never stored for replay.
- `nexus.rate-limit.store` follows `nexus.realtime.fanout` by default: more than
  one process means `redis`, otherwise each instance grants its own budget.

# ADR-033 - Cache-aside for project facts: stampede-safe, invalidated on write

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 6.3 asks for cache-aside, explicitly **not** bare `@Cacheable`, with:
- a TTL;
- invalidation on write;
- stampede protection;
- negative caching;
- hit/miss metrics;
- a before/after measurement.

A cache needs a target worth it. The hottest read was the **project row**:
- `ProjectAccessService` loads it for every issue request (to know the
  organization, visibility, archive flag and key);
- the realtime gateway does it again for **every outgoing message**
  (ADR-031).

Projects change rarely: only visibility and archive/restore.

## Decision

### `CacheAside<K, V>` (shared.application.cache)
It is in-process, plain Java plus Micrometer, behind a `Caches` registry.

| Concern | Mechanism |
|---|---|
| TTL | per cache; **+-10 % jitter** so entries loaded together do not expire together |
| Stampede | **single flight**: concurrent misses on a key share ONE load; the others wait for its result |
| Negative caching | "absent" is cached with a shorter TTL, so made-up ids cannot hammer the database |
| Invalidation on write | `invalidateOnWrite(key)` evicts **now**, again **after commit**, then broadcasts to other instances |
| The cache-aside race | a **per-key generation**: a load that started before an invalidation does not write its (possibly stale) value back |
| Metrics | `nexus.cache.requests{cache,result=hit/miss}`, `nexus.cache.loads`, `nexus.cache.invalidations`, `nexus.cache.size` |
| Bounded | past `maxEntries`, expired entries are swept; if it is still full, new values are not cached (correctness never depends on it) |
| Off switch | `nexus.cache.enabled=false` makes every cache a pass-through |

### What is cached: `ProjectFacts`
- The facts are `id`, `organizationId`, `key`, `visibility` and `archived`:
  an immutable snapshot, never the JPA entity.
  - TTL: 30 s.
  - Negative TTL: 5 s.
  - At most 50k entries.
- Read through the cache: `visibleRef`, `canSee`, `canManage` and
  `isInOrganization`, which are the issue-request and realtime hot paths.
- **Not cached, on purpose:**
  - **Membership and permission checks** (organization member, project
    member, `project.manage`). Caching them trades revocation latency for
    speed; that is ROADMAP 6.4, with its own trade-off.
  - **Write paths.** `requireActive` takes a row lock and must see the
    truth.
  - `getForMember`, which returns the entity to controllers.
- **Invalidated by** `ProjectMembershipService` after a visibility change
  and after archive/restore. These are the only writes to those facts; the
  project key is immutable (ADR-018).
  - Creation needs no invalidation: the id is a UUID generated at creation,
    so no negative entry can exist for it.

### Across instances
- `nexus.cache.invalidation` is `local` or `redis` and defaults to
  `nexus.realtime.fanout`. The rule is the same as for realtime: more than one
  process needs `redis`.
- With `redis`, invalidations are published on `nexus:cache-invalidate`, and
  **every** instance subscribes. Workers too, because outbox consumers check
  access through the cache.
- **Without** the bus, or if a broadcast is lost (best effort), another
  instance can serve its copy for **up to 30 s**. Visibility is
  security-relevant, so that is the documented worst case.
- Architecture rule R4 now lets `*.infrastructure.messaging` use Spring Data
  **Redis** as a transport. It still forbids JPA and repositories there.

## Measured (local, Testcontainers Postgres)
| `GET /issues/{id}` | statements |
|---|---|
| project facts not cached (cold) | 5 |
| cached (warm) | **4** |

That is one query less per issue request, and per realtime message per
subscriber. A latency benchmark was deliberately not asserted: on a local
container the difference is in the noise. The statement count is the stable
signal. Phase 9 metrics (`nexus.cache.*`) will show the real hit rate under
traffic.

## Known costs
- The per-key generation map grows by one small counter per key ever seen,
  which here means per project. That is bounded by the number of projects
  and acceptable at this scale.
- Each instance has its own memory copy. Hit rates are per instance.

## Verification
- `CacheAsideTest` (7 tests) covers:
  - hit and miss counting;
  - TTL with jitter;
  - the shorter negative TTL;
  - **20 concurrent misses causing 1 load**;
  - a load racing an invalidation is not stored;
  - eviction now and after commit, with the broadcast only after commit;
  - the disabled pass-through.
- `ProjectFactsCacheIntegrationTest` covers the measured 5 → 4 statements with
  a positive hit counter. **Turning a project private takes effect
  immediately**, with no stale access, and archiving is seen at once.
- `MultiInstanceRealtimeIntegrationTest`: a visibility change on instance A is
  enforced on instance B **within 2 s**, through Redis, not after B's 30 s
  TTL.
- Mutation testing killed 6 of 6 mutants:
  - no generation guard;
  - no single flight;
  - no after-commit eviction;
  - no negative caching;
  - the visibility change not invalidating;
  - a mute Redis bus.

# ADR-056 - The client address behind trusted proxies

**Status:** Accepted
**Date:** 2026-11-26

## Context

The per-IP limits on `/auth/*` (ADR-023, ADR-037) key on
`request.getRemoteAddr()`, and the rule has been "never parse
`X-Forwarded-For`": clients can forge it.

Phase 11 puts a backend-for-frontend in front of the API. The owner chose
that the Next.js server (`apps/web`) holds the tokens in httpOnly cookies and
proxies calls, so tokens never reach browser JavaScript. Every login then
reaches the API from the BFF's address, and the per-IP limit would throttle
ALL users together: one attacker could lock everybody out of login.

We also found a pre-existing risk. Spring Boot turns on forwarded-header
processing BY ITSELF when it detects Kubernetes and similar platforms. Tomcat's
default list of internal proxies trusts every private address (10/8,
172.16/12, 192.168/16, 127/8 and so on). Inside a cluster, any pod could have
forged its address and escaped the per-IP limits.

## Decision
- **The code keeps reading only `getRemoteAddr()`.** Tomcat's `RemoteIpValve`
  rewrites it, a standard and well-tested mechanism. We write no header
  parser of our own.
- **Configuration:**
  - `server.forward-headers-strategy` is pinned to `${NEXUS_FORWARD_HEADERS:none}`.
    The default is now explicitly off, including on platforms where Boot would
    auto-enable it.
  - `server.tomcat.remoteip.internal-proxies` is `${NEXUS_TRUSTED_PROXIES:}`, a
    regex of IP literals that is EMPTY by default (nobody trusted).
  - The header used is `x-forwarded-for`.
- **When enabled, only a peer in the list can set the address.** The valve
  walks the header from the RIGHT and skips trusted proxies. The first address
  it does not trust becomes the client. What a client writes to the left of
  what the proxy appended is ignored.
- **The BFF forwards exactly one address:** the peer it saw. See ADR-057.

## Consequences
- Running the web BFF needs `NEXUS_FORWARD_HEADERS=native` plus
  `NEXUS_TRUSTED_PROXIES` set to the BFF's address,
  e.g. `127\.0\.0\.1|0:0:0:0:0:0:0:1` when both run locally.
- **Tested through the real Tomcat** (`identity.ClientAddressIntegrationTest`;
  MockMvc skips the valves):
  - by default a forged header is ignored;
  - a peer not in the list is ignored;
  - behind a trusted peer each client has its own budget;
  - a forged left part does not buy a new budget;
  - without the header, the peer is the client.
- **Mutation testing:** both mutants were killed. One restored the platform
  default (trust all private ranges), the other read the wrong header.
- **The CLAUDE.md rule now reads** "`getRemoteAddr()` only, rewritten by Tomcat
  for `NEXUS_TRUSTED_PROXIES` only".

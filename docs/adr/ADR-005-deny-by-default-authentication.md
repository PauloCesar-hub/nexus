# ADR-005 - Deny-by-default authentication via an allowlist in the JWT filter

**Status:** Accepted
**Date:** 2026-11-23

## Context

`JwtAuthenticationFilter` validated a bearer token when present but let
anonymous requests through; each controller had to call
`CurrentPrincipalHolder.require()` itself. One forgotten call = a silently
public endpoint (ROADMAP 1.1). Separately, `/actuator/metrics`,
`/actuator/prometheus` and `/actuator/flyway` were exposed without
authentication and used by nothing.

Options:

1. **Allowlist in the existing filter** - small, keeps the current design.
2. **Adopt Spring Security** (`SecurityFilterChain`, `authorizeHttpRequests`,
   `anyRequest().authenticated()`) - the industry default, and the base for
   OAuth2/OIDC (Phase 3).

## Decision

Option 1, now. Spring Security is re-evaluated with OAuth2/OIDC (Phase 3),
after the Boot 4.x migration.

Why not Spring Security today:

- **Boot 4.x migration is due by 2027-02-28 (ROADMAP 0.7)** and Spring
  Security 7 changes the configuration API: we would write the config twice
  within three months.
- **ADR-004's CVE suppressions assume only `spring-security-crypto` is on the
  classpath.** Pulling in the full framework on 6.5.11 (no OSS fixes left)
  would make three suppressed CVEs (LDAP, DPoP, WebAuthn modules) potentially
  applicable.
- The defect is "anonymous requests reach controllers". An allowlist fixes
  exactly that in ~100 testable lines.

### Rules

The filter, for every request, in order:

1. **Non-canonical path -> 400 `malformed_request`.** Any `..`/`.` segment,
   `//`, `;` (path parameters), backslash, non-printable or non-ASCII char,
   or percent-encoded `.` `/` `\` `;` `%` NUL. The allowlist matches strings;
   Tomcat and Spring MVC normalise paths differently (`/auth/login/..;/me`
   class of bypasses). Rejecting anything that needs normalising - Spring
   Security's `StrictHttpFirewall` approach - removes the mismatch instead of
   trying to replicate two normalisers.
2. **Bearer token present but invalid -> 401 `invalid_token`**, also on
   public endpoints (fail closed; never downgrade to anonymous).
3. **No principal and not allowlisted -> 401 `unauthenticated`**, including
   unknown paths (anonymous callers cannot map routes).
4. Otherwise continue.

The allowlist (`shared.security.PublicEndpoints`) is exact method + path:
`POST /auth/register`, `POST /auth/login`, `GET /actuator/health`,
`GET /actuator/health/{group}`. Not public: `/auth/refresh`, `/auth/logout`
(501 stubs - open them when implemented), CORS preflight (no CORS yet).

Actuator: only `health` is exposed; discovery (`/actuator`) disabled.
Prometheus returns in Phase 9 on a separate management port.

`CurrentPrincipalHolder.require()` stays mandatory in controllers: defence in
depth and the way to obtain the principal.

## Verification

- `DenyByDefaultIntegrationTest` walks **every route registered in Spring
  MVC** and asserts 401 for anonymous callers, and pins the public set to
  exactly register + login. New endpoints are covered automatically.
- `PathBypassRealServerIntegrationTest` sends 10 bypass paths over a raw
  socket to the real embedded Tomcat (MockMvc skips Tomcat's URI parsing):
  all 400, none leak data.
- Unit: 29 canonical-path cases, 21 allowlist cases, 8 filter cases.
- Manual run against the booted app: same results.

## Consequences

- Forgetting `require()` no longer exposes an endpoint.
- Making something public is a deliberate two-file change (allowlist +
  pinned test) and should be called out in the PR.
- Any future endpoint needing percent-encoded path segments must revisit
  `CanonicalPaths` deliberately.
- Revisit when: adding OAuth2/OIDC (Phase 3), CORS, or role-based
  authorization - at that point Spring Security likely wins, and ADR-004's
  suppressions must be re-checked.

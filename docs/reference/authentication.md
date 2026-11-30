# Authentication, sessions and security controls

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## Authentication and sessions

```mermaid
flowchart LR
    subgraph access["access token — 15 min"]
        a1["HS256, pinned"]
        a2["sub · iss · aud · jti · iat · exp"]
        a3["no e-mail, no name"]
    end
    subgraph refresh["refresh token — 30 days"]
        r1["256 random bits, opaque"]
        r2["SHA-256 at rest"]
        r3["rotates on every use"]
        r4["family revoked on reuse"]
    end
    login["POST /auth/login"] --> access
    login --> refresh
    access -->|"expires"| rotate["POST /auth/refresh"]
    rotate --> access
    rotate --> refresh
```

Tokens carry **no personal data**. Need the e-mail or display name? Load the
user. The dev JWT secret is refused outside `dev`/`test` by `JwtSecretGuard`;
any other profile without `NEXUS_JWT_SECRET` fails at startup (ADR-009).

### Login and throttling

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as AuthRateLimitFilter
    participant T as LoginThrottle
    participant L as LoginService
    participant DB as PostgreSQL

    C->>F: POST /auth/login
    F->>F: per-IP sliding window: 30/min
    F->>T: key = e-mail AS TYPED
    alt window exhausted (5 / 15 min)
        T-->>C: 429 too_many_attempts + Retry-After
        Note over T,L: no BCrypt comparison at all —<br/>same for unknown addresses
    else allowed
        T->>L: attempt
        L->>DB: load user (may be absent)
        L->>L: exactly one BCrypt comparison
        alt valid
            L->>DB: commit throttle reset + refresh family
            L-->>C: 200 access + refresh
        else invalid
            L->>DB: commit attempt counter
            L-->>C: 401 invalid_credentials
        end
    end
```

Three deliberate properties:

- **One message, one code** for every rejection: `401 invalid_credentials`,
  whether the account exists or not.
- **One BCrypt comparison** per non-throttled path, including unknown e-mails,
  so timing does not enumerate accounts (ROADMAP 1.4).
- **Throttled attempts do none** — that is the point — and the throttle keys on
  the e-mail as typed, never on whether an account exists.

The per-account counters live in PostgreSQL (`login_throttles`), so they are
exact across instances. The per-IP windows live on the rate-limit store
(Redis when configured). A burst test fires 20 parallel logins and asserts
exactly 5 `401` and 15 `429` without deadlocking the pool (ADR-023).

### Refresh tokens

```mermaid
stateDiagram-v2
    [*] --> Active: login / register issues family
    Active --> Rotated: POST /auth/refresh
    Rotated --> Active: new token in the same family
    Active --> Revoked: logout
    Rotated --> Revoked: reuse of the OLD token
    Active --> Revoked: password change / reset / deactivation
    Note right of Revoked: reuse revokes the WHOLE family<br/>and records an audit event
```

- Rotation is unconditional on every use. A rotated token cannot be used again.
- Presenting a rotated token is treated as theft: the entire family is revoked
  and `REFRESH_TOKEN_REUSE_DETECTED` is audited (platform event, no tenant).
- Failures inside the refresh transaction are **returned**, not thrown, so the
  revocations commit; only then is the error raised to the caller.
- Anything that changes credentials or disables the account calls
  `RefreshTokens.revokeAll`.

### External OIDC

One external IdP is supported (ADR-021), Keycloak in compose:

```mermaid
flowchart LR
    tok["Bearer token"] --> alg{"alg"}
    alg -->|HS256| local["Nexus issuer<br/>pinned key"]
    alg -->|RS256 / ES256| ext["External issuer<br/>JWKS, pin issuer + audience"]
    alg -->|other| reject["401 invalid_token"]
    local --> principal["AuthenticatedPrincipal"]
    ext --> lookup{"(issuer, subject) known?"}
    lookup -->|yes| principal
    lookup -->|no| provision["provision a local account<br/>NO linking by e-mail"]
    provision --> principal
```

Each `alg` branch pins its algorithm **and** key type, so algorithm confusion is
impossible. `NEXUS_OIDC_ISSUER` empty means the external branch is off. JWKS is
fetched over HTTPS, except loopback/compose where HTTP is explicitly allowed.



## Security model

| Concern | Control |
|---|---|
| Authentication | Custom `JwtAuthenticationFilter`: deny-by-default allowlist, exact method + canonical path, `400` for non-canonical paths |
| Access tokens | HS256 pinned both ways, `iss`/`aud`/`jti`/`iat`/`exp` required, 30 s skew, **no PII** in claims |
| External tokens | RS256/ES256 only, `iss`+`aud` pinned, JWKS with refetch cooldown, algorithm confusion impossible |
| Refresh tokens | 256-bit opaque, SHA-256 at rest, rotation, family revocation on reuse, absolute family cap |
| Login | One BCrypt comparison per path; uniform `401`; dummy hash built through the port at startup |
| Credential attacks | Per-account throttle (5/15 min, PostgreSQL) + per-IP sliding windows + mail cooldown; 429 with `Retry-After` |
| Tenant isolation | Tenant from the addressed resource only; one per request; uniform `404`; dedicated tenant-escape tests |
| Authorization | Membership first (`404`), then permission (`403`); re-checked under the organization or project lock |
| Operational writes | Project row lock + membership `FOR SHARE` + visibility re-check under the locks (ADR-043) |
| Data at rest in logs | MDC carries `trace_id`, `span_id`, `user_id`, `tenant_id`, `event_id`; never tokens or passwords |
| Secrets | Dev JWT secret refused outside `dev`/`test` (`JwtSecretGuard`); production must set `NEXUS_JWT_SECRET` |
| Dependency risk | OWASP dependency-check gating at CVSS ≥ 7, with expiring, justified suppressions (ADR-004) |
| Known holes | Access tokens cannot be revoked one by one: after a logout or password change they work for up to 15 min. Deactivating the account takes effect at once. The full list is in the [threat model](../security/threat-model.md#residual-risks). Redis down degrades rate limits to per-instance |

The project does **not** use Spring Security's filter chain — only
`spring-security-crypto` for BCrypt. That is a deliberate decision
(ADR-005/009), revisited when OAuth2 support would come for free.

Tenant-escape testing follows `shared.TenantIsolationIntegrationTest`: a user
with a valid token who belongs to a **different real organization** must get a
response byte-identical (minus timestamp) to the nonexistent-id one; a rejected
write must leave the database untouched; writes are also tried with **wrong
inputs** (stale version), because error paths can run before the tenant check.
The same is done for the other tenant's child id under the caller's own scope.

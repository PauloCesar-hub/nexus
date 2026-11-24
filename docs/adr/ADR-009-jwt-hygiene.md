# ADR-009 - JWT hygiene: pinned HS256, iss/aud/jti, no personal data, guarded dev secret

**Status:** Accepted
**Date:** 2026-11-23

## Context

ROADMAP 1.9. Tests written first against the existing code failed 11/16.
Findings:

- **Algorithm inferred from key length.** `Keys.hmacShaKeyFor` + `signWith(key)`
  picked HS384 for the 52-byte dev secret (docs said HS256); the validator
  accepted any HMAC size.
- **No `iss`/`aud`/`jti`.** A token minted for another service with the same
  key would be accepted.
- **No `exp` = never expires.** jjwt accepts tokens without `exp`.
- **`iat` in the future** accepted.
- **Missing `sub` -> 500.** `UUID.fromString(null)` threw an uncaught NPE
  through the filter.
- **Personal data in the token.** `email` and `displayName` claims: a JWT is
  base64, readable by every log, proxy and browser storage that sees it, and
  stale after an email change.
- **Committed dev secret could run anywhere.** Nothing stopped a deployment
  using the default from `application.yml`, which is in git history - anyone
  could mint tokens for any user.

## Decision

- Issuer signs with `Jwts.SIG.HS256` explicitly; validator rejects any other
  `alg` header.
- Tokens carry `sub` (user id), `iss`, `aud`, `jti`, `iat`, `exp` - nothing
  else. Validator requires `iss`/`aud` (multi-valued `aud` including ours is
  accepted, per RFC 7519), `exp`, `iat`, `jti`, a UUID `sub`; 30 s clock skew;
  `iat` not in the future. Every failure is the same `InvalidTokenException`.
- `AuthenticatedPrincipal` is now just `userId`. `GET /me` loads the user via
  `identity.application.query.CurrentUserQuery`; a valid token of a deleted or
  deactivated user gets 401 there.
- `JwtSecretGuard` refuses to start when the secret starts with `dev-only-`
  unless at least one profile is explicitly selected and all active profiles
  are `dev` or `test`. Deployments supply a private signing secret.
- Settings (`issuer`, `audience`, `clock-skew-seconds`) have defaults in
  `JwtProperties`; only the secret must be provided.

## What `jti` does and does not do (honest note)

`jti` alone protects nothing: without a store of revoked ids, a stolen token
is valid until `exp`. It is added now so Phase 2 (refresh tokens, logout,
revocation denylist) has a stable handle, and for log correlation.

## Consequences / known limitations

- Tokens issued before this change (HS384, PII claims) are rejected - fine,
  no production users and 60-minute lifetimes.
- **Deactivation is not immediate** on endpoints that only use the user id:
  a deactivated user keeps access until the token expires (<= 60 min). Fix
  belongs with revocation / short-lived tokens + refresh (Phase 2).
- One extra DB read on `GET /me` (by primary key) - negligible.
- Running the Docker image now requires `NEXUS_JWT_SECRET`.

## Verification

- `JwtTokenValidatorTest` (17), `JwtSecretGuardTest` (12),
  `MeControllerIntegrationTest` (no PII in issued token; deactivated -> 401).
- Real image: `docker` profile without secret refuses to start; with a secret
  it starts, issues `{"alg":"HS256"}` tokens with only sub/iss/aud/jti/iat/exp,
  and `/me` returns email and name from the database.

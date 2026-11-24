# ADR-021 - OIDC: Nexus is a Resource Server, not an Authorization Server

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 3.2 asks for OAuth2 / OIDC with Authorization Code + PKCE, and for a
decision between:
- **(A)** acting as a Resource Server that trusts an external identity
  provider (IdP) such as Keycloak, Entra ID, Auth0 or Google;
- **(B)** building our own authorization server.

Option (B) means owning login UI, consent, client registration, the
authorization and token endpoints, PKCE verification, key rotation and
discovery. That is a large and security-critical surface, and mature
products already do it well. Option (A) gives SSO, MFA, social login and
PKCE for free, and the API only has to verify tokens correctly.

## Decision

**(A): Resource Server.** Nexus' own login (ADR-007/009/020) stays. In
addition, the API accepts access tokens from ONE configured OIDC provider.

### Token verification (`DelegatingTokenValidator`, the primary `TokenValidator`)
- Tokens are routed by their header `alg`:
  - `HS256` goes to Nexus' own tokens (`JwtTokenValidator`, unchanged).
  - `RS256` or `ES256` goes to the provider, if one is configured.
  - Anything else, including `none`, is rejected.
- Reading `alg` from the unverified header is safe because each branch pins
  its own algorithm and key type:
  - an RS256 token never reaches the HMAC validator;
  - the OIDC branch only uses **public** keys.
  - Test: an HS256 token "signed" with the provider's public key, which is the
    classic alg-confusion attack, gets a 401.
- External tokens require:
  - a signature by a key from the provider's JWKS (looked up by `kid`, which
    is required);
  - `iss` equal to `nexus.security.oidc.issuer`;
  - `aud` containing `nexus.security.oidc.audience` (default `nexus-api`): the
    provider must mint tokens **for this API**, so a token issued to another
    app is refused;
  - `exp` and `sub`; a clock skew of 30 s is tolerated.
- **JWKS** (`JwksKeyLocator`):
  - Keys are cached.
  - An unknown `kid` (key rotation at the provider) triggers a re-fetch, at
    most **one per cooldown** (30 s by default). Forged tokens with random
    `kid`s therefore cannot make us hammer the IdP.
  - A failed fetch keeps the old keys.
  - The `jwks-uri` must be https, except on loopback or with an explicit
    `allow-http-jwks` (docker compose network only). It decides which tokens
    are trusted.
- Off by default: with `NEXUS_OIDC_ISSUER` unset, RS256 tokens are simply
  rejected.

### Mapping external people to users (`ExternalSignIn`)
- A person is identified by **`(issuer, subject)`**, never by e-mail, which
  can change or be reassigned at the provider. The mapping is stored in
  `external_identities` (V13, unique `(issuer, subject)`).
- **First sign-in provisions the local user (just in time).** Conditions:
  - The provider must assert `email_verified = true`.
  - The address must be free locally. If a **local account already owns the
    e-mail, we refuse (401) and do NOT link.** Linking by e-mail alone would
    let whoever controls that address at the provider take over the local
    account. Explicit, authenticated linking is future work.
  - The new user starts e-mail-verified and gets a password hash of 256 random
    bits nobody knows. Password login is impossible until the person sets a
    password through the reset flow (ADR-019).
- A linked user who was deactivated gets a 401 and is never re-provisioned.
- **Concurrent first sign-ins of the same person** produce exactly one user and
  one link:
  - The loser fails on a unique constraint in its own transaction.
  - It may also find the address "taken" by the winner's fresh user.
  - Either way, the non-transactional orchestrator re-reads the link and uses
    the winner's.
- Cost: one indexed lookup per request with an external token (the link and
  the user). Nexus tokens are unaffected.

### PKCE and local dev
- PKCE runs between the client and the IdP. Its guarantee for us is that a
  stolen authorization code is useless without the verifier.
- `docker compose` now includes **Keycloak 26.4.2**, with realm `nexus`
  imported from `infra/keycloak/nexus-realm.json`:
  - public client `nexus-web` with **PKCE S256 required**, no implicit flow,
    no password grant;
  - an audience mapper that puts `aud=nexus-api` in access tokens;
  - a dev user, `dev@nexus.local`.
- The `docker` profile points the API at it.

## Consequences
- Nexus does not issue refresh tokens for external sessions. The client
  refreshes with the IdP. Logout is the IdP's (RP-initiated logout).
- Revoking an external session takes effect when its access token expires
  (5 minutes in the dev realm). That is the IdP's lifetime, not ours.
- Roles and tenants still come from Nexus (Organization context), not from
  IdP claims. Mapping IdP groups to roles is a later decision.
- Only one provider is supported. Several would need per-issuer config;
  the `(issuer, subject)` key already allows it.

## Verification
- `OidcResourceServerIntegrationTest` (11 tests) uses a fake provider: an
  in-process JWKS with generated RSA keys. It covers:
  - provisioning, and reuse of the same user afterwards;
  - wrong issuer, wrong audience, expired token, foreign signature, missing
    `kid`, HS256 alg confusion and `alg=none`: all 401, with nothing
    provisioned;
  - an unverified e-mail is refused;
  - no takeover of a local account;
  - a deactivated user is refused, checked on an endpoint that does not
    reload the user;
  - provider key rotation is picked up;
  - 5 unknown `kid`s cause one JWKS fetch;
  - 8 concurrent first sign-ins, repeated 3 times, produce one user;
  - Nexus' own tokens keep working.
- `OidcDisabledIntegrationTest`: with no provider configured, RS256 tokens get
  a 401.
- `ExternalSignInTest`: covers the race paths deterministically.
- Mutation testing killed 7 of 7 mutants:
  - linking by e-mail;
  - ignoring `email_verified`;
  - no JWKS cooldown;
  - no audience check;
  - no issuer check;
  - no re-read after a refusal;
  - ignoring deactivation.

  Two of them survived at first. One exposed a race that only reproduced by
  luck, so `ExternalSignInTest` was added. The other exposed a test that
  passed because `/me` reloads the user.
- **Manual end-to-end against the real Keycloak** (Authorization Code + PKCE
  from a script) showed:
  - no `code_challenge` gives `invalid_request`;
  - a wrong `code_verifier` gives `invalid_grant`;
  - the token is RS256 with `aud=nexus-api`;
  - `GET /me` returns 200 with the user provisioned and e-mail-verified;
  - `GET /organizations` returns 200;
  - a tampered signature gets a 401.

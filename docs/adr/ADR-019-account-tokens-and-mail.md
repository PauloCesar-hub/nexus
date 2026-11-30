# ADR-019 - Account lifecycle: single-use hashed tokens, mail after commit

**Status:** Accepted (session revocation gap narrowed by ADR-020)
**Date:** 2026-11-24

## Context

ROADMAP 2.8 needs e-mail verification, password reset and change, and account
deactivation. Two of these are reached by people who cannot log in, through a
link in an e-mail. That raises four questions: how the link's secret is
stored, how it stays single-use under concurrency, how the e-mail is sent
without leaking information or sending links that do not exist, and what
deactivation does to organizations.

## Decision

### Tokens
- Each token is 256 random bits (`SecureRandom`), base64url (43 characters).
  Only `SHA-256(token)` is stored in `user_tokens.token_hash` (V11, unique,
  CHECK for 64 lowercase hex characters).
  - A fast hash is enough because the input has full entropy, so there is no
    dictionary to try.
  - The lookup is an indexed equality.
  - A database leak gives nothing usable.
- Lifetimes: `EMAIL_VERIFICATION` 24 h, `PASSWORD_RESET` 30 min
  (`TokenPurpose`).
- Single use is enforced by `UPDATE ... SET used_at = now() WHERE id = ? AND
  used_at IS NULL`. Exactly one concurrent caller wins.
- A new token invalidates the user's pending tokens of the same purpose.
- Every bad token gets the same 400 `invalid_token` with the same body:
  unknown, expired, used, wrong purpose, malformed, or belonging to a
  deactivated user.

### Mail
- Port: `shared.application.mail.MailSender`. Adapter: `SmtpMailSender`
  (`spring-boot-starter-mail`). Mailpit `axllent/mailpit:v1.34.0` runs in
  `docker compose` (UI on :8025) and as a Testcontainer.
- `TransactionalMailer.sendAfterCommit` registers a transaction
  synchronization:
  - **After commit only**: a rolled-back transaction sends nothing.
  - **Asynchronous** (`applicationTaskExecutor`): SMTP latency never shows in
    response times. On `/auth/password/forgot` it would otherwise reveal which
    addresses have an account.
  - **Not through domain events**: the message contains the secret, and
    events may be persisted later (outbox).
  - **Best effort**: failures are logged without the recipient or body, and
    the user asks for a new link. A durable outbox is Phase 3.

### Links and SMTP (amended 2026-11-30)
- **The token is in the link's fragment:** `/verify-email#token=...` and `/reset-password#token=...`.
  Browsers never send the fragment, so the token stays out of access logs and redirects. The page
  keeps it in memory, removes it from the address bar, and sends it in the body of a Server Action.
  Both pages therefore need JavaScript.
- **Opening a link changes nothing.** Mail scanners open links, so the person has to click a button.
- **The pages existed only from this amendment on.** Until then, the links led to the web client's
  sign-in page, and the redirect copied the token into its `next` parameter.
- **A real relay needs `NEXUS_MAIL_USERNAME`, `NEXUS_MAIL_PASSWORD` and `NEXUS_MAIL_STARTTLS=true`.**
  A username means a login. STARTTLS is then required, and the certificate must be trusted and match
  the host. If any of this fails, nothing is sent. Set `NEXUS_MAIL_FROM` to an address the relay
  accepts. The defaults suit Mailpit, which uses neither. **A username WITHOUT
  `NEXUS_MAIL_STARTTLS=true` sends the password in plain text:** nothing refuses that combination.

### Endpoints

| Route | Auth | Result |
|---|---|---|
| `POST /auth/verify-email {token}` | public | 204 |
| `POST /auth/password/forgot {email}` | public | always 202, empty body, whatever the address |
| `POST /auth/password/reset {token, newPassword}` | public | 204; also marks the e-mail verified (the link proves inbox control) |
| `POST /me/verify-email/resend` | JWT | 202; 409 `email_already_verified` |
| `POST /me/password {currentPassword, newPassword}` | JWT | 204; 400 `invalid_current_password`; kills pending reset links |
| `POST /me/deactivate {currentPassword}` | JWT | 204; 409 `sole_owner` |

- The three public routes are added to `PublicEndpoints` and pinned in
  `DenyByDefaultIntegrationTest`.
- Registration sends the verification e-mail. `GET /me` gains
  `emailVerified`.
- Verification is not yet required for anything. Gating features on it is a
  product decision for later.
- Password change and deactivation require the current password, so a stolen
  access token alone cannot lock the owner out.
- A password change or reset sends a "your password was changed" notice.

### Deactivation and organizations
Identity must not depend on organization, because organization already
depends on identity. Identity therefore defines the port
`AccountDeactivationGuard`, and organization implements it with
`SoleOwnerDeactivationGuard`. The guard:
- locks each organization the user owns, in id order (ADR-013 discipline,
  no deadlock between guards);
- counts the OWNERs;
- blocks deactivation if the user is the only one.

It returns a boolean rather than throwing across `@Transactional` beans (see
CLAUDE.md).

## Known gaps (accepted for now)
- **Password changes revoke refresh sessions.** Already issued access tokens
  for active accounts expire on their own. Deactivation rejects subsequent
  uses of access tokens through the active-account check. See ADR-020.
- **Small timing difference on `forgot`.** A known address does two writes
  (invalidate, insert) that an unknown one does not. That is milliseconds, not
  the SMTP round trip. Rate limiting (Phase 3) is the real mitigation.
- **Changing e-mail addresses is not supported.** When it is added,
  verification tokens must be bound to the address they were sent to.

## Verification
- `AccountLifecycleIntegrationTest` (11 tests, real HTTP + real SMTP via
  Mailpit) covers:
  - a verification link works exactly once;
  - only the hash is stored;
  - all bad-token cases give a byte-identical body;
  - resend supersedes the old link;
  - `forgot` gives the same 202 for known, unknown and malformed addresses and
    sends nothing for unknown ones;
  - reset works, does not burn the link on a policy error, and verifies the
    e-mail;
  - 8 concurrent resets with one token produce exactly one 204;
  - a password change needs the current password and kills pending reset
    links;
  - a sole owner cannot deactivate, and can once there is a co-owner;
  - a deactivated account cannot log in, `/me` returns 401, its reset link is
    dead, and `forgot` sends nothing.
- `TransactionalMailerIntegrationTest` covers commit (sends), rollback (sends
  nothing) and no transaction (refuses).
- Mutation testing killed 6 of 7 mutants:
  - consume without `used_at IS NULL`;
  - a guard that always allows;
  - sending before commit;
  - a password change that keeps reset links;
  - `forgot` sending to inactive users;
  - a new token that does not supersede the old one.

  The 7th mutant consumed the token before the password policy check. It is
  equivalent, because the policy error rolls back the consumption too, so the
  guarantee comes from the transaction, not from the order of the checks.

Amendment of 2026-11-30:
- `SmtpTransportSecurityIntegrationTest` (5 tests, real servers) covers a delivery over TLS with a
  login. Nothing is delivered with a wrong password, an untrusted certificate, a certificate for
  another host, or a server without STARTTLS. Two mutants were caught: STARTTLS not required, and the
  host name not checked. Two changed nothing: `mail.smtp.auth=false`, because a username already
  causes a login (so that setting was removed), and removing the explicit host name check, which is
  also the library's default (kept as a pin).
- `apps/web/e2e/smoke.mjs` with `NEXUS_E2E_MAILPIT` follows the links in a browser and checks that
  no request URL contains a token.

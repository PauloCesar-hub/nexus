# ADR-007 - Password policy: NFC, 72-byte limit, no emoji or invisible characters

**Status:** Accepted
**Date:** 2026-11-23
**Decided by:** project owner (emoji rule); implementation details by review.

## Context

ROADMAP 1.5 flagged that password length was validated in characters while
BCrypt reads at most 72 **bytes**. Measuring before changing anything showed
three real problems, all reproduced against the running app:

1. **Silent truncation at login.** BCrypt ignores everything after byte 72.
   A user with a 72-byte password could sign in with that password **plus
   any suffix** (`matches()` returned true; the login endpoint returned 200).
2. **Byte limit vs character limit.** 37 x `é` = 37 characters but 74 bytes:
   it passed the DTO's 72-character check and then failed inside the
   encoder with a library message.
3. **Same visible password, different bytes.** `é` can be typed as one code
   point (NFC) or `e` + combining accent (NFD), depending on device/keyboard.
   They hash differently: a user registered on one device could not log in
   from another.

Separately, the owner decided that **emoji must not be allowed** in passwords,
to avoid bugs: emoji carry invisible variation selectors (U+FE0F), zero-width
joiners, skin-tone modifiers and flag sequences that differ between devices
and keyboards.

## Decision

A domain value object, `identity.domain.valueobject.PlainPassword`:

- **Both registration and login normalise to NFC.**
- **Registration policy** (after NFC):
  - minimum 8 characters, counted in code points;
  - maximum 72 bytes of UTF-8 (the error message explains that accented
    letters count as 2);
  - no emoji or pictographic symbols (Extended_Pictographic, emoji
    presentation, skin-tone modifiers, variation selectors, keycap, ZWJ, and
    the Unicode "other symbol" category);
  - only letters (any script), marks, digits, punctuation, maths, currency and
    modifier symbols, plus the plain space - no control, format, private-use
    or special space characters (NBSP, zero-width space, bidi overrides);
  - no leading/trailing space (rejected, not trimmed: what the user typed is
    what is stored).
- **Login applies no policy** (only NFC), so tightening the policy later never
  locks existing users out. A login input longer than 72 bytes is always
  rejected, after a comparison against the dummy hash so timing stays uniform
  (ROADMAP 1.4).
- Violations raise `InvalidPasswordException` -> `400 invalid_password` with a
  user-facing reason. The DTO keeps only a coarse size bound (256).

Rejected alternative: **pre-hashing** (SHA-256 then BCrypt) to lift the
72-byte limit. It works, but changes the stored-hash format, needs careful
encoding (base64, to avoid NUL bytes), and 72 bytes is already long enough
for a strong passphrase.

## Tradeoff (stated honestly)

NIST SP 800-63B recommends accepting all printable Unicode, emoji included,
for a larger password space. The emoji ban gives up a little entropy for
predictability across devices. Letters of every script and accents remain
allowed, which is where real users' passwords live.

## Consequences

- API contract change: a too-short password now returns
  `error: invalid_password` (with a reason) instead of
  `validation_failed` + `fieldErrors.password`. No clients exist yet.
- Accounts created before this change with NFD passwords would fail to log
  in after NFC normalisation. There are no production users, so no migration
  is needed; if that changes before rollout, try the raw form as a fallback
  once and rehash.
- Tests: 35 unit cases (`PlainPasswordTest`), login unit cases, and
  `PasswordPolicyIntegrationTest` (12 end-to-end cases with real BCrypt) - the
  latter failed 11/12 before the change.

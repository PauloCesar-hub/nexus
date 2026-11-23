# ADR-010 - Validation error contract: stable codes, English text, deterministic list

**Status:** Accepted
**Date:** 2026-11-23

## Context

ROADMAP 1.14. Bean-validation messages were rendered in the server's OS
locale (or the client's `Accept-Language`): "não deve estar em branco" on a
pt_BR machine, "must not be blank" on CI. Measured with a test first; it also
showed two more defects in the same response:

- `fieldErrors` was a map field -> message, so a field breaking two
  constraints (e.g. `"   "` as email: `@NotBlank` and `@Email`) reported only
  one of them;
- which one, and the order of fields, came from a `Set` - not deterministic.

Clients branching on prose would break whenever the server moved.

## Decision

- `spring.web.locale: en` + `spring.web.locale-resolver: fixed`: API text is
  English regardless of OS locale or `Accept-Language`.
- `fieldErrors` is a **list** of `{field, code, message}`, sorted by field
  then code. `code` is the constraint name (`NotBlank`, `Size`, `Email`, ...)
  and is the stable contract; `message` is for humans and may change.
- Clients localise on their side, keyed by `code`.

Example:

```json
{"status":400,"error":"validation_failed","message":"Request validation failed.",
 "fieldErrors":[{"field":"email","code":"Email","message":"must be a well-formed email address"},
                {"field":"email","code":"NotBlank","message":"must not be blank"}]}
```

## Consequences

- Breaking change to `fieldErrors` shape (map -> list). No clients exist yet;
  this is the cheapest moment to fix the contract.
- Domain errors (`invalid_request`, `invalid_password`, ...) already use
  stable `error` codes with English messages; this aligns field validation
  with them.
- `ValidationErrorsIntegrationTest` pins it: pt-BR, de-DE and no header give
  identical bodies; a double violation is reported fully, in the same order,
  10 times in a row.

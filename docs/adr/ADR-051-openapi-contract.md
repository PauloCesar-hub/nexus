# ADR-051 - A versioned OpenAPI contract, checked in CI

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 12.1 asks for API documentation:
- springdoc-openapi;
- a committed spec in `docs/api/`;
- examples for the 404-uniformity and 409 conflict contracts.

11.2 will generate the web client from that spec, so the spec is a CONTRACT,
not a nice-to-have. A spec that drifts from the code, or that lies about status
codes, would ship broken clients.

What a naive springdoc setup gets wrong here:
- **Statuses.** `ResponseEntity.status(CREATED)` is invisible to it, so 31
  handlers would be documented as 200 instead of 201, 202 or 204.
- **Operation ids** (`list_1`, `list_2`...) depend on registration order, so
  adding a controller renames other operations in generated clients.
- **Security.** It knows nothing of our deny-by-default filter (ADR-005).
- **The live `/v3/api-docs` endpoint** would be one more surface. Actuator
  already exposes only `health`.

## Decision
- **Library:** `springdoc-openapi-starter-webmvc-api` 3.2.1, which is built on
  Spring Boot 4.2. Generation only; no Swagger UI.
- **The contract is `docs/api/openapi.json`:** canonical, keys sorted, no
  `servers`. `OpenApiContractIntegrationTest` generates the spec and fails CI
  when it differs from the committed file.
  - Regenerate with `NEXUS_OPENAPI_WRITE=true`, then review the diff in the
    same PR.
  - **Versioned:** `info.version` = `nexus.api.version`. Write mode refuses a
    changed contract without a new version. If any operation disappeared, it
    refuses anything short of a new MAJOR version.
- **Security mirrors the filter, from one source of truth:**
  - a global bearer (JWT) requirement;
  - an empty security list on exactly the operations `PublicEndpoints` lists;
  - a test compares the two, and the live endpoint 401s without a token;
  - `PublicEndpoints` is now a public class so the document can read it. Its
    list stays private and unmodifiable.
- **Statuses:**
  - Handlers that answer 201, 202 or 204 declare it with
    `@ApiResponse(responseCode = ...)`.
  - `DocumentedStatusesTest` scans the controllers and fails if a method
    returns `HttpStatus.CREATED`, `HttpStatus.ACCEPTED` or `noContent()`
    without declaring it.
- **Errors (ADR-010) are documented as they really work:**
  - a `Problem` schema (`timestamp`, `status`, `error` matching `[a-z_]{1,40}`,
    `message`, optional `fieldErrors`);
  - 401 on protected operations;
  - 429 on all operations;
  - `default` = "any other status is a Problem", with two examples:
    - `not_found`: 404, the same body whether the resource does not exist or
      is not visible to you (ADR-014/022);
    - `version_conflict`: 409 with `currentVersion` (ADR-002).
  - Per-endpoint error CODES are not enumerated. They live in the ADRs, and
    listing every code on every operation would over-claim and rot.
- **Operation ids are `<Controller>_<method>`** (e.g. `Incidents_list`), and
  tags are the controller names. A test enforces uniqueness and the format.
- **The live endpoint `/v3/api-docs` is OFF by default**
  (`NEXUS_OPENAPI_ENABLED=false`). When enabled, it still requires a JWT: it is
  NOT in `PublicEndpoints`.

## Consequences
- **Any API change shows up in the PR as a diff of `docs/api/openapi.json`.**
  Reviewers see the contract change, not just the Java.
- **Renaming a controller method renames its operation id.** That is a
  contract change and needs a version bump. It is visible, not silent.
- **Not done:**
  - per-endpoint error codes;
  - request and response examples beyond the two error contracts;
  - a breaking-change check for removed request or response FIELDS. Only
    removed operations are caught. Field-level diffing (openapi-diff) is the
    next step if 11.2 needs it.

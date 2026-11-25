# Nexus API contract

`openapi.json` is the versioned contract of the HTTP API (ADR-051). It is
generated from the controllers, and CI fails when the code and this file differ.

**After changing the API:**

1. Bump `nexus.api.version` in `apps/api/src/main/resources/application.yml`:
   - MINOR for additions;
   - MAJOR if an operation was removed. The build refuses otherwise.
2. Regenerate the contract:
   ```bash
   cd apps/api
   NEXUS_OPENAPI_WRITE=true ./mvnw test -Dtest=OpenApiContractIntegrationTest
   ```
3. Review the diff of `docs/api/openapi.json` in the same PR.

**Rules that apply to every operation:**
- **Errors:** any error body is a `Problem` (ADR-010). Key on its `error` code,
  never on the message.
- **404:** "does not exist" and "you may not see it" are the same body, on
  purpose (ADR-014/022).
- **Security:** every operation needs `Authorization: Bearer <JWT>`, except the
  ones documented with an empty `security` list.

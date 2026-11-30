# A ten-minute tour of the API

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## A ten-minute tour

The tour uses only `curl` and `jq`. Replace ids where marked `<…>`.

**1 · Register, verify, log in.** Registration returns `201` with
`{id, email, displayName}`. Login returns an access token (15 min) and a refresh
token (30 days, rotating).

```bash
curl -s -X POST $API/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"correct horse battery staple"}'
```

```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "tokenType": "Bearer",
  "expiresInSeconds": 900,
  "refreshToken": "0f9c…",
  "refreshExpiresInSeconds": 2592000
}
```

**2 · Create an organization.** The caller becomes `OWNER` in the same
transaction.

```bash
curl -s -X POST $API/organizations -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Acme","slug":"acme"}'
```

**3 · Create a project.** `PRIVATE` is the default; `key` is immutable and
unique per organization.

```bash
curl -s -X POST $API/projects -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"organizationId\":\"$ORG\",\"name\":\"Platform\",\"key\":\"ENG\",\"visibility\":\"ORGANIZATION\"}"
```

**4 · Create an issue and read it by key.** The number comes from an atomic
`UPDATE … RETURNING`; the display key is derived.

```bash
curl -s -X POST $API/issues -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"projectId":"<project-id>","title":"Deploy pipeline","priority":"HIGH"}'

curl -s "$API/organizations/$ORG/issues/ENG-1" -H "Authorization: Bearer $TOKEN"
```

**5 · Move it through the workflow.** `expectedVersion` is mandatory. A stale
version returns `409 version_conflict` with the real `currentVersion`; an illegal
move returns `409 invalid_transition` with `allowed`.

```bash
curl -s -X PATCH $API/issues/<issue-id>/status -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"status":"IN_PROGRESS","expectedVersion":0}'
```

**6 · Comment and label.** Comments are plain text, 1–10 000 characters.
Labels are per project; attaching twice is a no-op.

```bash
curl -s -X POST $API/issues/<issue-id>/comments -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"body":"Reproduced on staging."}'

curl -s -X POST $API/projects/<project-id>/labels -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"backend","color":"#38bdf8"}'

curl -s -X POST $API/issues/<issue-id>/labels/<label-id> -H "Authorization: Bearer $TOKEN"
```

**7 · Define an environment and request a deployment.** A request returns
`202` with a `QUEUED` deployment; a worker runs one step per delivered event.
`release` is free text, and build metadata can force a failure (see
[Deployments](business-rules.md#deployments)).

```bash
curl -s -X POST $API/projects/<project-id>/environments -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"staging","tier":"STAGING"}'

curl -s -X POST $API/projects/<project-id>/environments/<env-id>/deployments \
  -H "Authorization: Bearer $TOKEN" -H 'Idempotency-Key: 3f1c9a7e' \
  -H 'Content-Type: application/json' -d '{"release":"1.4.2"}'

curl -s $API/projects/<project-id>/deployments/<deployment-id> -H "Authorization: Bearer $TOKEN"
```

**8 · Push a metric sample, get an incident.** A rule `error_rate GT 5 →
SEV2` opens at most one unresolved incident; the rule row is locked while
deciding, so two concurrent samples cannot burn two `INCIDENT-n` numbers.

```bash
curl -s -X POST $API/projects/<project-id>/alert-rules -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"metric":"error_rate","comparator":"GT","threshold":5,"severity":"SEV2"}'

curl -s -X POST $API/projects/<project-id>/metric-samples -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"metric":"error_rate","value":9.5}'
```

**9 · Automate a reaction.** `DEPLOYMENT_FINISHED` (any failure status) can open
an incident; `INCIDENT_OPENED` can add a note. The consumer claims
`(automation, event)` before acting, so a redelivery does nothing.

```bash
curl -s -X POST $API/projects/<project-id>/automations -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"Failed deploy -> incident","trigger":"DEPLOYMENT_FINISHED","statuses":["FAILED","ROLLBACK_FAILED"],"severity":"SEV2"}'
```

**10 · Read what happened.** The audit trail needs `audit.read` (OWNER/ADMIN);
notifications are personal; realtime is a STOMP connection with the token in
`CONNECT` only.

```bash
curl -s "$API/organizations/$ORG/audit-events?limit=20" -H "Authorization: Bearer $TOKEN"
curl -s "$API/me/notifications?unread=true" -H "Authorization: Bearer $TOKEN"
```

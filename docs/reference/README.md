# Reference

Detailed pages, moved from the README on 2026-11-30. Most of the text was written for the backend
up to roadmap 9.4, and each page says so at the top. If a page disagrees with the code, the
[ADRs](../adr/README.md) or the [API contract](../api/openapi.json), **they are right**.

| Page | What it covers |
|---|---|
| [API tour](tour.md) | The main API calls, one after another |
| [Features and business rules](business-rules.md) | What each area does and the rules it enforces |
| [Architecture](architecture.md) | Contexts, layers, a request from start to finish, tenants and locks |
| [Authentication and security controls](authentication.md) | Login, sessions, OIDC and a summary of the controls |
| [Domain model](domain-model.md) | Entities, states and invariants |
| [Events](events.md) | Audit, outbox, RabbitMQ, notifications and realtime |
| [Caching and rate limits](caching-and-rate-limits.md) | What is cached, and the request limits |
| [API guide](api.md) | Endpoints, errors, pagination and concurrency |
| [Data and configuration](data-and-configuration.md) | Migrations, environment variables and properties |
| [Telemetry](telemetry.md) | Logs, traces and metrics |
| [Testing](testing.md) | What the tests prove |

**Checked against the code on 2026-11-30:**
- the table of contexts and its diagram;
- which `NEXUS_*` variables in `application*.yml` were missing;
- the allowed runtime roles.

**Also updated:** the migration list, the note about deactivated accounts' tokens, and the claims
about the collector and the purge job. **Nothing else was checked.** Some diagrams are also
outdated: the architecture page's system context and runtime diagrams leave out the web client and
AI. Use the [container view](../architecture/container-view.md) instead.

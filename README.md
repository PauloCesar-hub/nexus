# NEXUS

NEXUS is a multi-tenant REST API for engineering teams to manage organizations,
projects, and issues. It runs as a modular monolith backed by PostgreSQL.

## What you can do

| Area | Capabilities |
| --- | --- |
| Account | Register, sign in, view your profile, verify email, reset or change your password, and deactivate your account. |
| Organizations | Create organizations and manage membership with role-based permissions. |
| Projects | Create private or organization-visible projects, manage project members, and archive or restore projects. |
| Issues | Create and find issues by UUID or a key such as `ENG-1`, filter and page through listings, assign issues, move them through a workflow, and send them to the trash or restore them. |
| Collaboration | Comment on issues and organize them with project labels. |

The API is the current deliverable. The browser client is planned in
[`apps/web`](apps/web/README.md). See the [roadmap](docs/ROADMAP.md) for
audit logging, asynchronous delivery, and deployment work.

## Run locally

**Prerequisites** — JDK 21, Docker with Compose, and internet access for the
first dependency and image downloads. The Maven Wrapper is included.

From the repository root, start the database and the local SMTP inbox, then run
the API on your host.

```bash
docker compose up -d --wait postgres mailpit
cd apps/api
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

| Service | Local address |
| --- | --- |
| REST API | http://localhost:8080 |
| Health check | http://localhost:8080/actuator/health |
| Mailpit inbox | http://localhost:8025 |
| PostgreSQL | `localhost:5432` |
| SMTP | `localhost:1025` |

Flyway applies database migrations on startup. The Compose stack includes an
optional Redis service for future use. Local credentials and the default JWT
signing key are for development. Configure your own secrets, database credentials,
SMTP relay, and public application URL when deploying.

Stop the local services from the repository root with `docker compose down`.
The named volumes preserve their data.

## Try the API

Register once, then sign in with the same credentials. Use a fresh email address
if the local database already contains the example account.

```bash
API=http://localhost:8080

curl --fail-with-body -sS "$API/auth/register" \
  -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"Nexus-local-password-2026","displayName":"Local Developer"}'

curl --fail-with-body -sS "$API/auth/login" \
  -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"Nexus-local-password-2026"}'
```

Copy the `accessToken` from the login response into the variable below.
Keep real session tokens out of logs and shared shell history.

```bash
TOKEN='<accessToken>'

curl --fail-with-body -sS "$API/me" \
  -H "Authorization: Bearer $TOKEN"

curl --fail-with-body -sS "$API/organizations" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"Engineering","slug":"engineering"}'
```

Use the returned organization `id` as `organizationId` in `POST /projects`,
along with a `name` and a `key` such as `ENG`. Use the returned project `id`
as `projectId` in `POST /issues`, along with a `title`. Both requests use
the same Bearer header.

To verify the account locally, find the confirmation email in Mailpit,
copy the `token` query parameter from its link, and send it as
`{"token":"<token>"}` to `POST /auth/verify-email`. The URLs in account
emails target the planned browser client.

### Session management

The login response includes an access token and a `refreshToken`. Send
`{"refreshToken":"<refreshToken>"}` to `POST /auth/refresh` to get a new
token pair. Replace the stored pair after each successful refresh and keep
only one refresh request in flight per session. Send the same request body
to `POST /auth/logout` to revoke the refresh session. Issued access tokens
remain valid until expiration.

### API conventions

- Protected routes require `Authorization: Bearer <accessToken>`.
- Paginated collections return `items` and `nextCursor`. Pass the cursor
  back as `?cursor=...` with the same filters and sort.
- Version-checked issue edits use the last returned `version` as
  `expectedVersion`. After a `409 Conflict`, reload the issue before retrying.

## Architecture and stack

The API uses Java 21, Spring Boot 4.2, Spring MVC, Spring Data JPA, PostgreSQL
16, and Flyway. Spring Boot Actuator serves health checks. Micrometer and
OpenTelemetry instrument the application, with OTLP export configured per
environment.

- [`apps/api`](apps/api) contains the identity, organization, project, issue,
  and shared modules, plus migrations and tests.
- [Architecture and ADRs](docs/architecture/system-context.md) cover system
  context and design decisions. See also the [ADR index directory](docs/adr).
- [`.github/workflows`](.github/workflows) contains the GitHub Actions checks
  for compilation, lint, tests, dependency scanning, and packaging.

## Validate changes

Run from `apps/api`. The integration suite uses Testcontainers and needs an
accessible Docker daemon.

```bash
./mvnw -B checkstyle:check
./mvnw -B test '-Dgroups=!integration'
./mvnw -B verify -Dgroups=integration
```

See [CONTRIBUTING.md](CONTRIBUTING.md) for the contribution workflow,
the [definition of done](docs/architecture/definition-of-done.md) for
acceptance criteria, and [SECURITY.md](SECURITY.md) for vulnerability reporting.

## License

[MIT](LICENSE).

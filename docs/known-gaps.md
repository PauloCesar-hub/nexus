# Known gaps

**Last reviewed:** 2026-12-01. This page covers what is missing or weak. Planned work is in the
[ROADMAP](ROADMAP.md).

## Product

- **Nexus does not deploy anything.** Deployments use a simulated executor. The states, steps,
  rollback and cancellation are real and tested, but nothing connects to a deployment system
  (ADR-039).
- **The web client covers almost all of the API** ([ADR-073](adr/ADR-073-web-management.md)). Metric
  samples can be sent only through the API. Names, the assignee search and the team picker use the first 100 members of
  the organization.
- **Importing moves issues, but not comments, attachments, authors, assignees, milestones or
  links** ([ADR-074](adr/ADR-074-import-export-and-repository-link.md)). It does not update issues
  already imported. Trello JSON does not work. Files really exported by Jira, Trello or Linear, or
  GitLab's CSV, have not been tested.
- **Nexus does not host code** and does not connect to other platforms. A repository is only a link.
- **Anyone who can reach the API can create an account.** There are no invitations, and nothing
  requires a confirmed e-mail.
- **There is no list of active sessions** and no "log out everywhere" option.
- **Trashed issues and archived projects are never purged.**
- **Missed realtime messages are not replayed.** Clients must reload from the API.

## Running in production

**Nexus has never run in production.**

- **There is no cloud environment.** Terraform (12.4) is deferred, and the Kubernetes manifests
  have only been tested on kind. They do not include a production database, Redis, e-mail service
  or RabbitMQ, or any backups.
- **The Kubernetes manifests do not set up SMTP login, TLS or a sender address.** The application
  supports them ([ADR-019](adr/ADR-019-account-tokens-and-mail.md)). The example overlay sets only the host
  and port. Nothing refuses an SMTP username without TLS.
- **Monitoring is not set up in Kubernetes,** so none of the alerts work there. There are also no
  alerts for a full database disk or unavailable pods.
- **There is no automatic deployment.** CI publishes images, and someone deploys them.
- **There are no production backups.** The scripts and the tested procedure cover only
  [one local machine](operations/backup.md).
- **RabbitMQ is off by default.** The worker then delivers events itself.
- **Dead events can only be replayed or dismissed with SQL**
  ([runbook](operations/runbooks.md#nexusoutboxdeadevents)). Nexus has no platform operator role.
- **Restarting the previous version after a failed migration has not been tested**
  ([migrations](operations/migrations.md#when-create-index-concurrently-fails)).
- **Load and chaos results come from one laptop.** They compare versions of Nexus. They do not
  show how much traffic production could handle.

## Security

The [threat model](security/threat-model.md#residual-risks) lists every remaining risk. Five are
**open**, with no decision yet or with work still to do:

- **R1:** PostgreSQL does not separate tenants. Only the application does.
- **R2 (reduced):** RabbitMQ has no TLS setting. PostgreSQL and Redis are protected
  ([ADR-072](adr/ADR-072-protected-data-stores.md)).
- **R3:** pods can connect to any destination.
- **R4:** the application uses the database owner's account, which can remove the audit trail's
  protection.
- **R10:** old account link tokens (e-mail confirmation and password reset) are never deleted.
  Refresh tokens and login throttle rows are (ADR-071).

## Code and documentation

- **Most of the [reference pages](reference/README.md) have not been checked since roadmap 9.4.**
- **ADR-024 gives an old number of audit event types.** The code is right.
- **`application.yml` still says `milestone: sprint-0-engineering-foundation`.**
- **The learning notes were written afterwards, from project records.** Their "Your turn"
  questions are unanswered on purpose.

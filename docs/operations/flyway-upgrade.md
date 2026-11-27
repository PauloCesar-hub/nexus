> Rules for writing new migrations: [migrations.md](migrations.md) (ADR-060).

# Flyway upgrade checks

Read the successful migration history of each target database before deployment.
The released migration chain has V16 for audit, V17 for the outbox, and V18 for
the account token issuance index. An earlier development build used V16 for
that same index. A checksum mismatch on V16 is a deployment blocker.

Use a consistent backup and restore it to a separate database for the migration
rehearsal. Databases at V15 or on the released migration chain follow the normal
Flyway upgrade. For a database that applied the development V16, preserve its
migration history and data and arrange a reviewed reconciliation on the copy
before deployment. Confirm that the released V16 audit schema, V17 outbox schema,
and V18 index are present and that Flyway validation passes. A generic repair
can acknowledge a checksum without applying the audit schema.

V19 binds project grants to the organization membership that authorized them.
It backfills grants for current memberships and removes obsolete grants. Stop
old API instances before applying V19, since writes from an older binary lack
the membership reference. Before enabling traffic, verify that a private
project remains inaccessible after an organization member leaves and rejoins,
even while the outbox relay is paused.

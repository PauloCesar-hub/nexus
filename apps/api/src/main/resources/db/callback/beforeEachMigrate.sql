-- ADR-060: a migration that needs a lock gives up after ${lockTimeout} instead of queueing.
-- Without it, an ALTER TABLE waiting behind one long transaction blocks EVERY query on that
-- table behind itself - the classic migration outage. Failing fast is safe: the migration is
-- rolled back and the deployment retries.
-- A SESSION setting on purpose: Flyway has connections of its own (spring.flyway.url), closed
-- after migrating, so it cannot leak into the application's pool. SET LOCAL does not work here:
-- Flyway runs this callback outside the migration's transaction (MigrationLockTimeoutIntegrationTest).
SET lock_timeout = '${lockTimeout}';

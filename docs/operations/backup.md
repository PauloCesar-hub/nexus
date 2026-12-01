# Local backup and restore

For a Nexus that runs on one machine with `docker compose`. **This is not a production procedure:**
there is no schedule, no copy on another machine, no encryption and no point-in-time recovery. If
the disk is lost, so are the backups.

**Check the image first:** `docker inspect nexus-postgres --format '{{.Config.Image}}'`. If it is
`postgres:16-alpine`, the container predates pgvector and uses the OLD volume:
- **recreating it starts an EMPTY database** on a new volume. The old data stays in the old volume;
- migration V30 cannot run on that image, so a current version of Nexus cannot start with it.

To keep the data, follow [Moving local data](ai.md#moving-local-data-to-the-pgvector-image).

## Back up

```bash
scripts/local-backup.sh
```

- It only reads the database. Nexus can keep running: `pg_dump` takes a consistent snapshot.
- It restores the backup into a throwaway container with no network. The file is kept only if that
  works. This proves that the file restores, not that every row is right.
- Files go to `~/nexus-backups` (`NEXUS_BACKUP_DIR` changes it), readable only by you. They contain
  personal data and password hashes, and nothing deletes old ones.

**Back up before starting a version that has new migrations.** Migrations are not undone by going
back to an older version.

## Restore

1. Stop the api, the worker and any SQL client. The script refuses to run while anything is
   connected.
2. Restore the file:
   ```bash
   scripts/local-restore.sh ~/nexus-backups/<file>.dump
   ```
3. Clear cached data, so that Nexus does not use facts from the newer database:
   ```bash
   docker exec nexus-redis redis-cli FLUSHDB
   ```
4. Start Nexus. It applies any migrations that the backup does not have.

**The script checks the backup before it changes anything.** It must be a Nexus database. If there
is already a Nexus database, the backup's migrations must match it: the same ones with the same
checksums, or only the first ones.

**It refuses a backup that is newer than the current database,** for example after you restore an
older one. Start the Nexus version that made the newer backup, so it updates the database. Then stop
it, and restore again.

The backup is restored into a new database first, so a bad file does not touch the current one. The
two databases are then renamed in one transaction. **The previous one is kept** as
`nexus_before_<time>`. Once you are sure that you no longer need it, drop it yourself.

**Going back in time has effects outside the database:**
- events that were not yet delivered when the backup was made are delivered again. If RabbitMQ is
  on, its queues may also hold events from after the backup, which the restored database does not
  know about;
- sessions and passwords go back to what they were then, so a session revoked since can work again;
- metric history in Mimir and e-mails already sent do not change.

## Simulated data

`scripts/local-demo-data.sh` adds one invented company to the local database: 100 people, 42
projects, about 2,500 issues, and their comments, teams, deployments and incidents. It is for seeing
how Nexus looks in daily use, **not a load test**.

1. Stop Nexus. The script refuses to run while Nexus uses the database, or if the database already
   has simulated accounts.
2. Run `scripts/local-demo-data.sh`. It takes a few minutes and makes a backup first.
3. Start Nexus. `~/nexus-demo/login.txt` (readable only by you) has the accounts to try, the password
   they share, and the backup's path.

- **It uses the API, not SQL,** so permissions, workflows, the audit log and notifications are the
  real ones. A temporary API on 127.0.0.1 runs without request limits. The limits of the
  normal Nexus do not change.
- **Existing accounts are not changed,** and they cannot see the simulated company.
- **E-mails go to the local Mailpit.** Addresses end in `.example`, a reserved domain that cannot
  exist. So do the repository links, so their clone commands do not work.
- **Only issues have older dates** (up to a year). Most of them were imported, so an owner or admin is
  their creator. Comments, deployments, incidents and the audit log are from the time of the run.
- **To undo it, restore that backup.** Nothing else removes the data, because the audit log cannot be
  edited. **It also removes everything done in Nexus after the backup.**
- If it stops midway, restore the backup before trying again.

## What was tested

On 2026-11-30, on throwaway containers (one laptop, RabbitMQ off), with `62ffc27` (schema 30) as the
previous version and `003a9f5` (schema 33) as the new one. The database had 20 issues and 200,025
outbox events, 100 of them dead. The rehearsal script is not in the repository and does not run
in CI.

| Check | Result |
|---|---|
| Migrations V31 to V33 with existing data, while the previous version runs | Index valid, constraint validated, same number of rows in every table |
| Both versions running on schema 33 | Both create issues, with the same session |
| The previous version restarts on schema 33 | It starts and creates issues, and no event is left undelivered |
| Restore while Nexus is connected | Refused |
| Restore of a truncated file | Refused. Same number of rows as before, and no extra database |
| Restore of the backup | Same number of rows as at backup time in every table, schema 30. The newer database is kept |
| After the restore | Login works, deleting audit events is still refused, and the new version migrates to schema 33 |

**Not tested:**
- sustained traffic during the migrations (the previous version was running, but idle);
- a restart after a FAILED migration;
- restoring on another machine or PostgreSQL version;
- comparing the content of every row: only the row counts were compared;
- the effects outside the database listed above, including RabbitMQ.

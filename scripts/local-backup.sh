#!/usr/bin/env bash
# Backs up the LOCAL Nexus database and proves that the backup restores (docs/operations/backup.md).
# Reads the database only. The file holds personal data: it is readable by you alone, and lives
# outside the repository.
set -euo pipefail
umask 077

container="${NEXUS_DB_CONTAINER:-nexus-postgres}"
directory="${NEXUS_BACKUP_DIR:-$HOME/nexus-backups}"
image="$(docker inspect --format '{{.Config.Image}}' "$container")"
file="$directory/nexus-$(date -u +%Y%m%dT%H%M%SZ)-$$.dump"
check="nexus-backup-check-$$"

mkdir -p "$directory"
trap 'docker rm -f "$check" >/dev/null 2>&1 || true; rm -f "$file.partial"' EXIT

docker exec "$container" pg_dump -U nexus -d nexus --format=custom > "$file.partial"

# The same image, with no published port and deleted at the end.
docker run -d --rm --name "$check" --network none \
  -e POSTGRES_DB=nexus -e POSTGRES_USER=nexus -e POSTGRES_HOST_AUTH_METHOD=trust "$image" >/dev/null
# 127.0.0.1: the image's temporary first server listens only on its socket.
ready=false
for _ in $(seq 1 60); do
  if docker exec "$check" pg_isready -q -h 127.0.0.1 -U nexus -d nexus; then ready=true; break; fi
  sleep 1
done
[ "$ready" = true ] || { echo "The test database did not start. No backup was kept." >&2; exit 1; }
docker exec -i "$check" pg_restore -U nexus -d nexus --exit-on-error < "$file.partial"
summary="$(docker exec "$check" psql -U nexus -d nexus -v ON_ERROR_STOP=1 -At -c \
  "SELECT 'schema version ' || (SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1)
     || ', ' || (SELECT count(*) FROM users) || ' users, ' || (SELECT count(*) FROM issues) || ' issues, '
     || (SELECT count(*) FROM audit_events) || ' audit events'")"
[ -n "$summary" ] || { echo "The restored copy has no Flyway history. No backup was kept." >&2; exit 1; }

mv "$file.partial" "$file"
echo "Backup restored and checked: $summary"
echo "$file"

#!/usr/bin/env bash
# Restores a LOCAL backup made by local-backup.sh (docs/operations/backup.md).
# The current database is RENAMED, never dropped. Stop the api and the worker first.
set -euo pipefail

container="${NEXUS_DB_CONTAINER:-nexus-postgres}"
file="${1:?usage: local-restore.sh <file.dump>}"
[ -s "$file" ] || { echo "No such backup, or it is empty: $file" >&2; exit 1; }
stamp="$(date -u +%Y%m%d%H%M%S)_$$"
restored="nexus_restored_$stamp"
previous="nexus_before_$stamp"

sql() { docker exec -i "$container" psql -U nexus -d postgres -v ON_ERROR_STOP=1 -qAt "$@"; }

connections="$(sql -c "SELECT count(*) FROM pg_stat_activity WHERE datname = 'nexus'")"
if [ "$connections" != 0 ]; then
  echo "$connections connection(s) to the database. Stop the api, the worker and any SQL client first." >&2
  exit 1
fi

# The whole backup goes into a NEW database first: a bad file never touches the current one.
sql -c "CREATE DATABASE $restored TEMPLATE template0"
if ! docker exec -i "$container" pg_restore -U nexus -d "$restored" --exit-on-error < "$file"; then
  sql -c "DROP DATABASE $restored"
  echo "The backup could not be restored. The current database was not changed." >&2
  exit 1
fi

# Both renames commit together. They fail, changing nothing, if something connected meanwhile.
if ! sql --single-transaction -c "ALTER DATABASE nexus RENAME TO $previous" \
    -c "ALTER DATABASE $restored RENAME TO nexus"; then
  sql -c "DROP DATABASE $restored"
  echo "Something connected to the database. It was not changed." >&2
  exit 1
fi
echo "Restored. The previous database was kept as $previous."
echo "Before starting Nexus, clear cached data: docker exec nexus-redis redis-cli FLUSHDB"

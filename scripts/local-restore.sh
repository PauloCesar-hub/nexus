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

# Validate the restored schema, then compare against the installed Flyway history when
# recovering over an existing Nexus database. A newly provisioned database may have no history.
history() {
  sql -d "$1" -c "SELECT installed_rank, version, script, checksum
    FROM public.flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank"
}
compatible() {
  local candidate installed has_history
  candidate="$(history "$restored")" || return 1
  if [[ "$candidate" != $'1|1|V1__init.sql|'* ]]; then
    return 1
  fi
  sql -d "$restored" -c "SELECT u.id, o.id, p.id, i.id, a.id
    FROM public.users u, public.organizations o, public.projects p, public.issues i, public.audit_events a
    LIMIT 0" >/dev/null || return 1
  # From here on the dump is a Nexus database: only the order of the versions can be wrong.
  has_history="$(sql -d nexus -c "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL")" || return 1
  if [[ "$has_history" = t ]]; then
    installed="$(history nexus)" || return 1
    if [[ "$installed"$'\n' != "$candidate"$'\n'* ]]; then
      if [[ -n "$installed" && "$candidate"$'\n' = "$installed"$'\n'* ]]; then newer=yes; fi
      return 1
    fi
  fi
}
newer=no
if ! compatible; then
  sql -c "DROP DATABASE $restored"
  if [ "$newer" = yes ]; then
    echo "This backup is from a newer Nexus than the current database. The current database was not changed." >&2
    echo "Start the Nexus version that made the backup, so it updates the database. Then stop it, and run this again." >&2
    exit 1
  fi
  echo "The dump does not match the installed Nexus schema. The current database was not changed." >&2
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

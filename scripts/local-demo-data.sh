#!/usr/bin/env bash
# Adds one SIMULATED company (100 people, 42 projects) to the LOCAL Nexus database, through the API.
# Stop Nexus first. Details and how to undo it: docs/operations/backup.md
#
# 1. Backs up the database and checks that the backup restores. That backup is the way back: the
#    audit log cannot be edited, so nothing else removes this data.
# 2. Starts a temporary API on 127.0.0.1 only, without request limits. Creating 100 accounts would
#    hit them. The limits of the normal Nexus do not change.
# 3. Runs scripts/demo-data.mjs, waits until every event is delivered, and stops that API.
#
# Every simulated account has the same random password. It is saved for you alone in
# ~/nexus-demo/login.txt and is never printed.
set -euo pipefail
umask 077

root="$(cd "$(dirname "$0")/.." && pwd)"
container="${NEXUS_DB_CONTAINER:-nexus-postgres}"
db_port="${NEXUS_DEMO_DB_PORT:-5432}"
mail_port="${NEXUS_DEMO_MAIL_PORT:-1025}"
directory="${NEXUS_DEMO_DIR:-$HOME/nexus-demo}"
port=18081

if [ -x /usr/libexec/java_home ] && found="$(/usr/libexec/java_home -v 25 2>/dev/null)"; then
  export JAVA_HOME="$found"
fi
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
"$java" -version 2>&1 | grep -q 'version "25' || { echo "Nexus needs JDK 25. Set JAVA_HOME to it." >&2; exit 1; }

sql() { docker exec "$container" psql -U nexus -d nexus -v ON_ERROR_STOP=1 -At -c "$1"; }

# The container and the published port must be the same database. Otherwise the backup would be
# of one database and the data would go into another.
[ "$(docker port "$container" 5432/tcp | head -1)" = "127.0.0.1:$db_port" ] \
  || { echo "$container must publish PostgreSQL on 127.0.0.1:$db_port only." >&2; exit 1; }
# A running Nexus would have its own caches and its own worker.
[ "$(sql "SELECT count(*) FROM pg_stat_activity WHERE datname = 'nexus' AND backend_type = 'client backend'
          AND application_name = 'PostgreSQL JDBC Driver'")" = 0 ] \
  || { echo "Nexus (or another Java program) is using this database. Stop it first." >&2; exit 1; }
if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then echo "Port $port is already in use." >&2; exit 1; fi
# By account, not by company: after a run that stopped early, a new one would replace the only copy
# of the password.
if [ "$(sql "SELECT count(*) FROM users WHERE email LIKE '%@aurora.example'")" != 0 ]; then
  echo "This database already has simulated accounts. Nothing was changed."
  exit 0
fi

mkdir -p "$directory"
echo "Building..."
(cd "$root/apps/api" && ./mvnw -q clean package -DskipTests) > "$directory/build.log" 2>&1 \
  || { echo "The build failed: $directory/build.log" >&2; exit 1; }
cp "$root"/apps/api/target/nexus-api-*.jar "$directory/nexus-api.jar"

echo "Backing up first..."
backup="$(NEXUS_DB_CONTAINER="$container" "$root/scripts/local-backup.sh" | tee /dev/stderr | tail -1)"

password="$(openssl rand -hex 12)"
api=
trap 'kill $api 2>/dev/null || true; wait 2>/dev/null || true; rm -f "$directory/nexus-api.jar"' EXIT
trap 'exit 1' INT TERM
(cd "$directory" && exec env SPRING_PROFILES_ACTIVE=local SERVER_ADDRESS=127.0.0.1 SERVER_PORT=$port \
  NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true NEXUS_JWT_SECRET="$(openssl rand -hex 32)" NEXUS_JWT_EXPIRATION_MINUTES=120 \
  SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$db_port/nexus" \
  NEXUS_REALTIME_FANOUT=local NEXUS_MAIL_HOST=127.0.0.1 NEXUS_MAIL_PORT="$mail_port" \
  NEXUS_RATE_LIMIT_USER_CAPACITY=1000000 NEXUS_RATE_LIMIT_TENANT_CAPACITY=10000000 \
  "$java" -jar nexus-api.jar --nexus.security.rate-limit.enabled=false) > "$directory/api.log" 2>&1 &
api=$!
ready=false
for _ in $(seq 1 90); do
  kill -0 "$api" 2>/dev/null || break
  if curl -sf "http://127.0.0.1:$port/actuator/health" >/dev/null; then ready=true; break; fi
  sleep 1
done
[ "$ready" = true ] || { echo "The temporary API did not start: $directory/api.log" >&2; exit 1; }

# Saved before anything is created, so a failure midway still leaves usable accounts.
printf 'Password of every simulated account: %s\nBackup from before: %s\n' "$password" "$backup" > "$directory/login.txt"
if ! NEXUS_DEMO_API="http://127.0.0.1:$port" NEXUS_DEMO_PASSWORD="$password" node "$root/scripts/demo-data.mjs" | tee "$directory/seed.log"; then
  echo "It stopped midway, so the data is incomplete. Restore this backup: $backup" >&2
  exit 1
fi
grep '^Accounts to try' "$directory/seed.log" >> "$directory/login.txt"

echo "Delivering the remaining events..."
pending=1
for _ in $(seq 1 900); do
  pending="$(sql "SELECT count(*) FROM outbox_events WHERE published_at IS NULL AND dead_at IS NULL")"
  [ "$pending" = 0 ] && break
  sleep 1
done
[ "$pending" = 0 ] || echo "$pending events are still waiting. Nexus delivers them when it starts." >&2
echo "Ready. Accounts and password: $directory/login.txt"
echo "To undo it, restore this backup (docs/operations/backup.md): $backup"

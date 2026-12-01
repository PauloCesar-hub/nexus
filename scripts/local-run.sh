#!/usr/bin/env bash
# Builds and runs Nexus (api + web) on this machine only: http://localhost:3000. Ctrl-C stops both.
# Start the databases first: docker compose up -d postgres redis mailpit
# With --dashboards it also starts Grafana (http://localhost:3001) and sends it metrics, traces
# and logs. Those containers keep running after Ctrl-C (how to stop them: apps/web/README.md).
# With --ai the project assistant uses small models from the Ollama on this machine, for help and
# tests only: its answers are often wrong (docs/operations/ai.md). It never downloads a model.
#
# Both servers listen on 127.0.0.1 only. The JWT secret is new on every start, so nothing known
# can sign a token. A signed-in browser needs a new access token after a restart, and gets one
# from its refresh token.
set -euo pipefail

profiles=local
ai=
for option in "$@"; do
  case "$option" in
    --dashboards) profiles=local,otel ;;
    --ai) ai=yes ;;
    *) echo "usage: local-run.sh [--dashboards] [--ai]" >&2; exit 1 ;;
  esac
done

# Fixed, never from the caller's environment: without --ai the AI is off, and with it the only
# provider is this machine's Ollama, with these two models (ADR-049).
chat_model=qwen2.5:0.5b
embedding_model=nomic-embed-text
ai_settings=(NEXUS_AI_PROVIDER=none NEXUS_AI_RAG=false)
if [ -n "$ai" ]; then
  ollama=http://127.0.0.1:11434
  models="$(curl -sf --noproxy '*' --max-time 5 "$ollama/api/tags")" \
    || { echo "Ollama is not answering on this machine. Open it, or start Nexus without --ai." >&2; exit 1; }
  for model in "$chat_model" "$embedding_model:latest"; do
    case "$models" in
      *"\"name\":\"$model\""*) ;;
      *) echo "Ollama does not have $model. To download it: ollama pull $model" >&2; exit 1 ;;
    esac
  done
  ai_settings=(NEXUS_AI_PROVIDER=ollama NEXUS_AI_RAG=true NEXUS_AI_OLLAMA_URL="$ollama"
    NEXUS_AI_OLLAMA_MODEL="$chat_model" NEXUS_AI_EMBEDDING_MODEL="$embedding_model")
fi

root="$(cd "$(dirname "$0")/.." && pwd)"
logs="${NEXUS_LOCAL_LOGS:-$HOME/nexus-logs}"
umask 077
mkdir -p "$logs"

# macOS: JAVA_HOME often points at another JDK, so look for 25 even when it is set.
if [ -x /usr/libexec/java_home ] && found="$(/usr/libexec/java_home -v 25 2>/dev/null)"; then
  export JAVA_HOME="$found"
fi
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
"$java" -version 2>&1 | grep -q 'version "25' || { echo "Nexus needs JDK 25. Set JAVA_HOME to it." >&2; exit 1; }
for port in 8080 3000; do
  if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then
    echo "Port $port is already in use. Is Nexus already running?" >&2
    exit 1
  fi
done

if [ "$profiles" = local,otel ]; then
  # grafana brings prometheus, tempo, loki, the collector, alertmanager and the exporters with it.
  (cd "$root" && docker compose --profile observability up -d grafana)
fi

echo "Building (logs in $logs)..."
(cd "$root/apps/api" && ./mvnw -q clean package -DskipTests) > "$logs/build.log" 2>&1 \
  || { echo "The API build failed: $logs/build.log" >&2; exit 1; }
(cd "$root/apps/web" && { [ -d node_modules ] || npm ci; } && npm run build) >> "$logs/build.log" 2>&1 \
  || { echo "The web build failed: $logs/build.log" >&2; exit 1; }
# A copy: a later build must not replace the file under a running JVM.
cp "$root"/apps/api/target/nexus-api-*.jar "$logs/nexus-api.jar"

api= web=
trap 'kill $api $web 2>/dev/null || true; wait 2>/dev/null || true' EXIT
trap 'exit 0' INT TERM

(cd "$logs" && exec env SPRING_PROFILES_ACTIVE="$profiles" NEXUS_OTEL_COLLECTOR=127.0.0.1 SERVER_ADDRESS=127.0.0.1 \
  NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true "${ai_settings[@]}" \
  SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/nexus \
  NEXUS_JWT_SECRET="$(openssl rand -hex 32)" NEXUS_APP_BASE_URL=http://localhost:3000 \
  NEXUS_FORWARD_HEADERS=native NEXUS_TRUSTED_PROXIES='127\.0\.0\.1|0:0:0:0:0:0:0:1' \
  "$java" -jar nexus-api.jar) > "$logs/api.log" 2>&1 &
api=$!
(cd "$root/apps/web" && exec env NODE_ENV=production HOSTNAME=127.0.0.1 PORT=3000 \
  NEXUS_API_URL=http://127.0.0.1:8080 NEXUS_WEB_INSECURE_COOKIES=true node server.mjs) > "$logs/web.log" 2>&1 &
web=$!

for _ in $(seq 1 90); do
  kill -0 "$api" 2>/dev/null || { echo "The API stopped: $logs/api.log" >&2; exit 1; }
  kill -0 "$web" 2>/dev/null || { echo "The web app stopped: $logs/web.log" >&2; exit 1; }
  if curl -sf http://127.0.0.1:8080/actuator/health >/dev/null && curl -sf http://127.0.0.1:3000/healthz >/dev/null; then
    echo "Nexus is ready: http://localhost:3000 (account e-mails: http://localhost:8025). Ctrl-C stops it."
    if [ "$profiles" = local,otel ]; then echo "Dashboards: http://localhost:3001"; fi
    if [ -n "$ai" ]; then echo "Assistant: on, with $chat_model. Its answers are often wrong: check them."; fi
    while kill -0 "$api" 2>/dev/null && kill -0 "$web" 2>/dev/null; do sleep 2; done
    echo "A server stopped. Logs: $logs" >&2
    exit 1
  fi
  sleep 1
done
echo "Nexus did not become ready. Logs: $logs" >&2
exit 1

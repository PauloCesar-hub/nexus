#!/usr/bin/env bash
# End-to-end test of the Kubernetes manifests (ROADMAP 12.3, ADR-062) on a throwaway kind cluster.
#
#   infrastructure/kubernetes/test/kind-e2e.sh            # builds both images from apps/
#   NEXUS_API_IMAGE=nexus-api:ci NEXUS_WEB_IMAGE=nexus-web:ci .../kind-e2e.sh   # CI: the SCANNED images
#   NEXUS_KIND_KEEP=true ...                              # leave the cluster running afterwards
#
# Proves, in order: the policy (both overlays, server-validated), Pod Security "restricted" is
# ENFORCED, every pod rolls out (probes pass, non-root, read-only root fs), the ingress serves
# web and api, the NetworkPolicy refuses an intruder pod, the browser e2e passes THROUGH the
# ingress, and a rolling restart of api and web drops no request.
# Needs: docker, kind, kubectl, node (apps/web e2e), python3, openssl, curl, jq.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../.." && pwd)
k8s="$root/infrastructure/kubernetes"
cluster=${NEXUS_KIND_CLUSTER:-nexus-e2e}
kind=${KIND:-kind}
web="http://web.localhost:8088"
api="http://api.localhost:8088"
API_SERVICE="nexus-api.nexus"   # the api Service, from inside the cluster
CURL_IMAGE="curlimages/curl:8.17.0@sha256:935d9100e9ba842cdb060de42472c7ca90cfe9a7c96e4dacb55e79e560b3ff40"
# Contour (ingress controller for the TEST cluster), pinned by version AND content hash.
CONTOUR_URL="https://raw.githubusercontent.com/projectcontour/contour/v1.33.8/examples/render/contour.yaml"
CONTOUR_SHA256="5738381ac751bf5983c6125f6ee0489b2e2ab2b8bf732c7de409476f3b103696"

failures=0
pass() { echo "PASS $*"; }
fail() { echo "FAIL $*"; failures=$((failures + 1)); }
step() { echo; echo "== $*"; }

cleanup() {
  if [[ "${NEXUS_KIND_KEEP:-false}" != "true" ]]; then
    "$kind" delete cluster --name "$cluster" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

step "cluster"
"$kind" delete cluster --name "$cluster" >/dev/null 2>&1 || true
"$kind" create cluster --name "$cluster" --config "$here/kind-config.yaml" --wait 120s
kubectl config use-context "kind-$cluster" >/dev/null

step "ingress controller (Contour)"
contour=$(mktemp)
curl -sSfL "$CONTOUR_URL" -o "$contour"
echo "$CONTOUR_SHA256  $contour" | shasum -a 256 -c - >/dev/null || { echo "contour.yaml checksum mismatch"; exit 1; }
kubectl apply -f "$contour" >/dev/null
rm -f "$contour"

step "images"
api_image=${NEXUS_API_IMAGE:-}
web_image=${NEXUS_WEB_IMAGE:-}
if [[ -z "$api_image" ]]; then docker build -q -t nexus-api:local "$root/apps/api" >/dev/null; api_image=nexus-api:local; fi
if [[ -z "$web_image" ]]; then docker build -q -t nexus-web:local "$root/apps/web" >/dev/null; web_image=nexus-web:local; fi
docker tag "$api_image" nexus-api:kind
docker tag "$web_image" nexus-web:kind
"$kind" load docker-image nexus-api:kind nexus-web:kind --name "$cluster"

step "namespace and out-of-band secrets (never in the repository)"
kubectl apply -f "$k8s/base/namespace.yaml" >/dev/null
kubectl -n nexus create secret generic nexus-secrets \
  --from-literal=NEXUS_JWT_SECRET="$(openssl rand -hex 32)" \
  --from-literal=SPRING_DATASOURCE_PASSWORD="$(openssl rand -hex 16)" >/dev/null

step "policy (server-validated render of BOTH overlays)"
for overlay in kind production; do
  if kubectl kustomize "$k8s/overlays/$overlay" | kubectl apply --dry-run=server -o json -f - \
      | python3 "$here/policy.py" --overlay "$overlay"; then
    pass "policy: overlay $overlay"
  else
    fail "policy: overlay $overlay"
  fi
done

step "Pod Security 'restricted' is enforced by the cluster"
if kubectl -n nexus run privileged-probe --image="$CURL_IMAGE" --restart=Never \
    --overrides='{"spec":{"containers":[{"name":"privileged-probe","image":"'"$CURL_IMAGE"'","securityContext":{"privileged":true}}]}}' \
    >/dev/null 2>"$here/.psa.err"; then
  kubectl -n nexus delete pod privileged-probe --now >/dev/null 2>&1 || true
  fail "a privileged pod was admitted into the nexus namespace"
else
  grep -q "violates PodSecurity" "$here/.psa.err" && pass "a privileged pod is rejected (PodSecurity restricted)" \
    || fail "privileged pod rejected for another reason: $(head -1 "$here/.psa.err")"
fi
rm -f "$here/.psa.err"

step "deploy"
kubectl -n projectcontour rollout status deployment/contour --timeout=180s >/dev/null
kubectl -n projectcontour rollout status daemonset/envoy --timeout=180s >/dev/null
kubectl apply -k "$k8s/overlays/kind" >/dev/null
for workload in statefulset/postgres deployment/redis deployment/smtp deployment/nexus-api deployment/nexus-worker deployment/nexus-web; do
  if kubectl -n nexus rollout status "$workload" --timeout=300s >/dev/null; then
    pass "rollout $workload"
  else
    fail "rollout $workload"
    kubectl -n nexus get pods -o wide
    kubectl -n nexus describe "$workload" | tail -20
    kubectl -n nexus get events --field-selector type=Warning --sort-by=.lastTimestamp | tail -10
    kubectl describe node | grep -A8 "Allocated resources"
  fi
done
[[ $failures -eq 0 ]] || { echo "deploy failed - stopping"; exit 1; }
# The HPA owns the replica count (min 2): wait until it has scaled the Deployments up.
for d in nexus-api nexus-web; do
  for _ in $(seq 1 60); do
    [[ "$(kubectl -n nexus get deploy "$d" -o jsonpath='{.status.readyReplicas}')" -ge 2 ]] 2>/dev/null && break
    sleep 2
  done
  ready=$(kubectl -n nexus get deploy "$d" -o jsonpath='{.status.readyReplicas}')
  [[ "${ready:-0}" -ge 2 ]] && pass "$d has $ready ready replicas (HPA minReplicas)" || fail "$d has ${ready:-0} ready replicas, want >= 2"
done

step "ingress"
code() { curl -s -o /dev/null -m 10 -w '%{http_code}' "$@" || true; }
for _ in $(seq 1 30); do [[ "$(code "$web/healthz")" == 200 ]] && break; sleep 2; done
[[ "$(code "$web/login")" == 200 ]] && pass "web via ingress: /login 200" || fail "web via ingress: /login $(code "$web/login")"
[[ "$(code "$api/actuator/health/readiness")" == 200 ]] && pass "api via ingress: readiness 200" || fail "api via ingress"
headers=$(curl -s -m 10 -D - -o /dev/null "$web/login" || true)
grep -qi '^x-frame-options: DENY' <<<"$headers" && grep -qi '^cache-control: no-store' <<<"$headers" \
  && pass "web security headers survive the ingress" || fail "web security headers missing"

step "NetworkPolicy: only the ingress controller and the web pods reach the api"
probe() {   # namespace, labels -> HTTP status of a curl to the api Service ("000" = no connection)
  # The SAME restricted-compliant pod in every case (numeric uid: the image's user is a name),
  # so a denial can only come from the NetworkPolicy - the control case proves the pod works.
  local name="probe-$RANDOM" overrides
  local target="http://${API_SERVICE}:8080/actuator/health/liveness"
  overrides=$(jq -cn --arg name "$name" --arg image "$CURL_IMAGE" --arg target "$target" '{spec: {
    automountServiceAccountToken: false,
    securityContext: {runAsNonRoot: true, runAsUser: 100, runAsGroup: 101, seccompProfile: {type: "RuntimeDefault"}},
    containers: [{name: $name, image: $image,
      args: ["-s", "-o", "/dev/null", "-m", "5", "-w", "%{http_code}", $target],
      securityContext: {allowPrivilegeEscalation: false, readOnlyRootFilesystem: true, capabilities: {drop: ["ALL"]}}}]}}')
  # Not `run --rm -i`: attaching can miss the output of a container that already exited, and an
  # empty answer must never pass for "denied". Run to completion, then read the logs.
  kubectl -n "$1" run "$name" --image="$CURL_IMAGE" --restart=Never --labels="$2" \
    --overrides="$overrides" >/dev/null
  local phase=""
  for _ in $(seq 1 90); do
    phase=$(kubectl -n "$1" get pod "$name" -o jsonpath='{.status.phase}' 2>/dev/null || true)
    [[ "$phase" == Succeeded || "$phase" == Failed ]] && break
    sleep 1
  done
  kubectl -n "$1" logs "$name" 2>/dev/null || echo "no-output(phase=$phase)"
  kubectl -n "$1" delete pod "$name" --now >/dev/null 2>&1 || true
}
kubectl create namespace intruder >/dev/null
# "000" = curl got no connection (the policy drops it). Anything else - including no output -
# is a failure of the check, never a pass.
out=$(probe intruder "app=intruder"); [[ "$out" == "000" ]] && pass "a pod in another namespace cannot reach the api ($out)" || fail "intruder namespace: expected 000, got ${out:-nothing}"
out=$(probe nexus "app=intruder"); [[ "$out" == "000" ]] && pass "an unlabelled pod in the nexus namespace cannot reach the api ($out)" || fail "unlabelled pod: expected 000, got ${out:-nothing}"
out=$(probe nexus "app.kubernetes.io/name=nexus-web"); [[ "$out" == "200" ]] && pass "(control) a pod labelled as web reaches the api" || fail "(control) web-labelled pod could not reach the api ($out) - the denial checks prove nothing"
kubectl delete namespace intruder --wait=false >/dev/null

step "browser e2e through the ingress (apps/web/e2e/smoke.mjs)"
if (cd "$root/apps/web" && NEXUS_E2E_WEB="$web" NEXUS_E2E_API="$api" node e2e/smoke.mjs); then
  pass "browser e2e"
else
  fail "browser e2e"
fi

step "rolling restart of api and web drops no request (maxUnavailable 0, readiness, preStop)"
log=$(mktemp)
( end=$((SECONDS + 600))
  while [[ $SECONDS -lt $end && ! -f "$log.stop" ]]; do
    echo "api $(code "$api/actuator/health/liveness")" >>"$log"
    echo "web $(code "$web/login")" >>"$log"
  done ) &
loader=$!
sleep 3
kubectl -n nexus rollout restart deployment/nexus-api deployment/nexus-web >/dev/null
kubectl -n nexus rollout status deployment/nexus-api --timeout=300s >/dev/null
kubectl -n nexus rollout status deployment/nexus-web --timeout=300s >/dev/null
sleep 10   # the old pods' preStop + drain window
touch "$log.stop"; wait "$loader" || true
total=$(wc -l <"$log" | tr -d ' ')
bad=$(grep -vc ' 200$' "$log" || true)
if [[ "$total" -gt 50 && "$bad" -eq 0 ]]; then
  pass "rolling restart: $total requests, 0 failed"
else
  fail "rolling restart: $total requests, $bad not 200: $(grep -v ' 200$' "$log" | sort | uniq -c | head -5 | tr '\n' ';')"
fi
rm -f "$log" "$log.stop"

echo
if [[ $failures -eq 0 ]]; then echo "kind e2e: all checks passed"; else echo "kind e2e: $failures check(s) FAILED"; exit 1; fi

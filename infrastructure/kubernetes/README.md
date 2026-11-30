# Kubernetes manifests (ROADMAP 12.3, ADR-062)

Kustomize: one cluster-agnostic `base/` and two overlays.

| Path | What |
|---|---|
| `base/` | Namespace (Pod Security **restricted**), ConfigMap, api / worker / web Deployments, Services, Ingress, HPA, PDB, NetworkPolicies |
| `overlays/kind/` | Throwaway test cluster: local images, `*.localhost` hosts, Contour, and TEST-ONLY Postgres, Redis and SMTP |
| `overlays/production/` | A real cluster: images pinned by DIGEST (`release/`, generated), example endpoints to replace, `ghcr-pull` |
| `test/kind-e2e.sh` | Builds a kind cluster and proves the manifests work. It also runs in CI ("Kubernetes (kind)") |
| `test/policy.py` | Policy over the SERVER-validated render of an overlay |

## Workloads

| Workload | Role | Replicas | Probes |
|---|---|---|---|
| `nexus-api` | `NEXUS_RUNTIME_ROLES=api`: HTTP | HPA 2-6 (CPU 70%), PDB `minAvailable: 1` | `/actuator/health/liveness` (startup, liveness) and `/actuator/health/readiness` (readiness state + DB) |
| `nexus-worker` | `NEXUS_RUNTIME_ROLES=worker`: outbox relay, consumers, indexer | 1 | same as the api |
| `nexus-web` | BFF (ADR-057) | HPA 2-4, PDB `minAvailable: 1` | `/healthz`, answered by `server.mjs` and never dependent on the API |

**Rollouts.**
- `maxUnavailable: 0`: a new pod is ready before an old one goes.
- `preStop` sleeps 5 s while the endpoints drop the pod, then Spring's graceful
  shutdown runs.
- Migrations run at startup, so they must be expand/contract (ADR-060).

**Every pod:**
- runs as a non-root user, with numeric UIDs in both images;
- has a read-only root filesystem, with `emptyDir` for `/tmp` and Next's
  cache;
- drops all capabilities, uses `seccomp: RuntimeDefault` and mounts no
  ServiceAccount token;
- sets requests and a memory limit. The JVM uses `MaxRAMPercentage=75`.

**More than one process** means `NEXUS_REALTIME_FANOUT=redis` (ADR-032).
Cache invalidation and rate limits follow it. The policy test fails if it is
`local`.

## Networking and the client address

- **Default deny.** The api accepts connections only from the web pods and
  the ingress controller's namespace. The web accepts only the controller.
- **XFF trust.** Because of that, the api can trust X-Forwarded-For from the
  pod network (`NEXUS_TRUSTED_PROXIES`, ADR-056), and the web can trust the
  controller's rightmost entry (`NEXUS_WEB_BEHIND_PROXY=true`). **Never relax
  the NetworkPolicy without revisiting both:** any pod that can reach the api
  could forge a client address.
- **Egress is not restricted yet.** That would need DNS plus every dependency
  and the AI provider.

## Secrets: out of band, never in git

```bash
kubectl -n nexus create secret generic nexus-secrets \
  --from-literal=NEXUS_JWT_SECRET="$(openssl rand -hex 32)" \
  --from-literal=SPRING_DATASOURCE_PASSWORD='<the database password>' \
  --from-literal=NEXUS_REDIS_PASSWORD='<the Redis password>'   # production only
# production only: the authority that signed the database's and Redis's certificates (public)
kubectl -n nexus create configmap nexus-datastore-ca --from-file=ca.crt='<certificate file>'
# production only: pull access to the private GHCR packages
kubectl -n nexus create secret docker-registry ghcr-pull --docker-server=ghcr.io \
  --docker-username=<user> --docker-password=<token with read:packages>
```

`SPRING_PROFILES_ACTIVE=kubernetes`, so `JwtSecretGuard` refuses the built-in
dev secret (ADR-009). A missing key keeps the pod in
`CreateContainerConfigError`, so it never starts with a default. The policy
test fails on any `Secret` in a render, and on a literal env value whose name
ends in SECRET, PASSWORD, TOKEN or KEY.

## Deploying a release (production overlay)

```bash
infrastructure/kubernetes/test/set-release.sh release.json   # from a "Publish images" run (ADR-061)
kubectl apply -k infrastructure/kubernetes/overlays/production
kubectl -n nexus rollout status deployment/nexus-api deployment/nexus-worker deployment/nexus-web
```

**Nexus refuses to start without verified TLS and passwords** for PostgreSQL and Redis (ADR-072,
[guide](../../docs/operations/data-stores.md)).

Before the first deploy, replace the example values in
`overlays/production/kustomization.yaml`:
- domain;
- the pod network regex;
- the ingress controller's namespace and class;
- the database, cache and SMTP endpoints;
- the TLS secret.

**The ingress controller's connect timeout must be 1 s (ADR-066, chaos finding F3).** A lost
pod's IP does not refuse connections; it does not answer. With ingress-nginx's 5 s default,
every request routed to the lost pod waited 5 s before the retry, and throughput fell to near
zero until readiness removed the pod (up to 10 s). The base Ingress sets this through
ingress-nginx annotations, and `test/policy.py` enforces it. For any other controller, the
overlay sets the equivalent. On Contour and Envoy, for example, that is the cluster connect
timeout. The cluster's monitoring should also alert on unavailable replicas
(`kube_deployment_status_replicas_unavailable` from kube-state-metrics).

12.4 (Terraform) supplies these for AWS. The HPAs need metrics-server or any
`metrics.k8s.io` provider. Without one they stay at `minReplicas`.

## Testing

```bash
infrastructure/kubernetes/test/kind-e2e.sh        # needs docker, kind, kubectl, node, python3, jq
NEXUS_KIND_KEEP=true infrastructure/kubernetes/test/kind-e2e.sh   # keep the cluster to look around
```

Checks, in order:
1. Policy on BOTH overlays, using the server dry-run with the cluster's
   defaults.
2. A privileged pod is rejected, which proves Pod Security is enforced.
3. Every rollout completes, and api and web reach 2 ready replicas.
4. Web and api answer through the ingress, with the security headers intact.
5. An intruder pod in another namespace, and an unlabelled pod in `nexus`,
   cannot reach the api. As a control, the same pod labelled as web can.
6. The browser e2e (`apps/web/e2e/smoke.mjs`) passes through the ingress.
7. A rolling restart of api and web under constant load fails no request.

kind publishes the ingress on `127.0.0.1:8088` only. `*.localhost` resolves
to `::1` first, and Docker Desktop's IPv6 forward accepted connections
without delivering them, so `::1` is deliberately not published.

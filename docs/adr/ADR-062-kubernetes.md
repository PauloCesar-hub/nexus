# ADR-062 - Kubernetes: restricted pods, deny-by-default network, tested on kind

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 12.3 asks for these, with config and secret handling where the dev
JWT secret never ships:
- Deployment, Service, Ingress, HPA;
- rolling update, readiness and liveness probes;
- resource limits.

No target cluster exists yet; 12.4 provisions one on AWS. The constraints
come from earlier ADRs:
- api and worker are one image with two roles (ADR-030);
- more than one process needs Redis fan-out (ADR-032);
- the API trusts X-Forwarded-For only from configured proxies (ADR-056);
- the web BFF owns the client address (ADR-057);
- images are deployed by digest (ADR-061).

## Decision

**Layout.** A Kustomize `base` plus overlays, using no Helm and no templating
language. `kubectl` renders them by itself.
- `kind` is a test cluster with TEST-ONLY Postgres, Redis and SMTP.
- `production` pins the images by digest through a GENERATED `release/`
  component (`test/set-release.sh release.json`), and holds example
  endpoints that an operator, or 12.4, replaces.

**Workloads.**
- `nexus-api` runs role api, under an HPA from 2 to 6 and a PDB.
- `nexus-worker` runs role worker, with 1 replica (its work is claimed in the
  database).
- `nexus-web` runs under an HPA from 2 to 4 and a PDB.
- api and web have no `replicas` field: the HPA owns the count, and a fixed
  value would undo its choice on every apply.

**Probes.**
- **Liveness** never depends on the database, so a DB outage does not restart
  every pod.
- **Readiness** includes the DB (application.yml).
- **Startup** allows 3 minutes for the JVM plus Flyway.
- **Web `/healthz`** is answered by `server.mjs`, which listens only after
  Next is prepared, and never checks the API.

**Rollouts.**
- `maxUnavailable: 0, maxSurge: 1`.
- A `preStop` sleep of 5 s (the native sleep action, so no shell is needed),
  then graceful shutdown.
- Migrations at startup must be expand/contract (ADR-060).

**Pod security, enforced by the cluster.**
- The namespace is labelled `pod-security.kubernetes.io/enforce: restricted`.
- Every pod is non-root, with no privilege escalation, all capabilities
  dropped, a RuntimeDefault seccomp profile, a read-only root filesystem with
  `emptyDir` mounts for writable paths, and no ServiceAccount token.
- Both images now declare NUMERIC users: api 10001, web 1000. A user NAME
  cannot be verified by `runAsNonRoot`, and the kubelet refuses such pods.

**Network, deny-by-default for ingress.**
- The api accepts connections only from the web pods and the ingress
  controller's namespace. The web accepts only the controller. The test
  dependencies accept only api and worker.
- This is what makes `NEXUS_TRUSTED_PROXIES` = the pod network safe: no other
  pod can open a connection and forge a client address.
- Egress is left open for now.

**Ingress.**
- It is the standard `networking.k8s.io/v1` Ingress: controller-agnostic,
  with the class set by the overlay.
- Two hosts: web for browsers, api for API clients (OIDC, webhooks).
- TLS is terminated at the controller.
- The test cluster uses Contour (CNCF, Envoy), pinned by version and
  SHA-256. ingress-nginx was retired in 2026.

**Secrets** are created out of band and never committed: `nexus-secrets`, and
`ghcr-pull` in production. `SPRING_PROFILES_ACTIVE=kubernetes` makes
`JwtSecretGuard` refuse the dev secret, and a missing key prevents the pod
from starting.

**Policy test** (`test/policy.py`, standard library only). It runs over the
SERVER dry-run JSON of each overlay, with the cluster's defaults applied. It
encodes the rules above:
- namespace;
- security context;
- requests and memory limit;
- probes;
- image tag, and digest in production;
- no Secret objects and no literal secret env values;
- `maxUnavailable: 0`;
- HPA (min >= 2) and PDB;
- Redis fan-out;
- no placeholders left;
- default-deny NetworkPolicy;
- Pod Security label.

**End-to-end** (`test/kind-e2e.sh`, and the CI job "Kubernetes (kind)" on the
SCANNED images). It checks the policy, Pod Security enforcement, rollout,
ingress, the NetworkPolicy against an intruder pod with a positive control,
the browser e2e through the ingress, and a rolling restart under load.
`publish` now also needs this job: only what deployed is published.

## Found by the e2e

1. **The overlay's own resources do not inherit the base's `namespace`.**
   The test dependencies landed in `default`. Fixed, and a policy rule was
   added.
2. **The `::1` port mapping on Docker Desktop accepted connections without
   delivering them.** `*.localhost` resolves to `::1` first, so nothing
   reached the ingress. Fix: publish the IPv4 loopback only.
3. **Two web replicas logged users out.** Single-flight refresh is per
   process (ADR-057). Parallel requests on different replicas presented the
   same refresh token, the API saw reuse, and it revoked the family. The
   owner decided: a reuse grace window in the API (ADR-020 amendment, a
   separate PR).

## Rejected

- **Helm.** A chart adds a templating language and a release store for two
  overlays. Kustomize is built into kubectl.
- **A migration Job before the rollout.** It adds ordering machinery. With
  expand/contract (ADR-060), migrating at startup is safe, and Flyway's lock
  serializes concurrent pods.
- **`replicas` on HPA-managed Deployments**, and **CPU-less limits.** A
  memory limit is required; the CPU limit is generous (2) to avoid
  throttling JVM startup.
- **Sticky sessions** for the refresh problem (see above).

## Consequences

- **Cluster-specific values** live in the production overlay as examples:
  domain, pod CIDR, controller namespace and class, endpoints, TLS. A deploy
  with a placeholder fails the policy.
- **HPA scaling needs a metrics provider.** The e2e checks that the HPA
  brings api and web to `minReplicas`, not that load scales them.
- **Realtime across api replicas** goes through Redis. The browser e2e
  exercises it, but which replica serves a request is up to the load
  balancer, so cross-replica fan-out is not deterministically proven by this
  run (it is by `MultiInstanceRealtimeIntegrationTest`, ADR-032).

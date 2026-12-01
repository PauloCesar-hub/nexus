#!/usr/bin/env python3
"""Policy test for the rendered manifests (ROADMAP 12.3, ADR-062). Standard library only.

Input: the JSON a SERVER dry-run returns (`kubectl apply --dry-run=server -o json`), i.e. the
objects as the API server would store them, defaults included. Usage:

    kubectl kustomize overlays/production | kubectl apply --dry-run=server -o json -f - \
      | python3 test/policy.py --overlay production

Exit 1 and one line per violation. Each rule says WHY (the ADR it protects).
"""
import argparse
import json
import re
import sys

APP_IMAGES = ("nexus-api", "nexus-web")
# Spring reads one setting under many names: A_B, AB, a.b, a-b, or nested JSON.
UNPROTECTED = re.compile(r"ALLOW[\W_]*UNPROTECTED[\W_]*DATA[\W_]*STORES", re.I)
PROFILES = re.compile(r"SPRING[\W_]*PROFILES", re.I)
SECRET_NAME = re.compile(r"(SECRET|PASSWORD|TOKEN|KEY)$")


def objects(document):
    if document.get("kind") == "List":
        return document.get("items", [])
    return [document]


def pod_spec(obj):
    kind = obj.get("kind")
    if kind in ("Deployment", "StatefulSet", "DaemonSet", "Job"):
        return obj["spec"]["template"]["spec"]
    if kind == "Pod":
        return obj["spec"]
    return None


def check(items, overlay):
    errors = []
    by_kind = {}
    for obj in items:
        by_kind.setdefault(obj["kind"], {})[obj["metadata"]["name"]] = obj
    err = lambda obj, msg: errors.append(f'{obj["kind"]}/{obj["metadata"]["name"]}: {msg}')

    # 1. Secrets are created out of band (ADR-009/062): never rendered from the repository.
    for obj in by_kind.get("Secret", {}).values():
        err(obj, "a Secret must not be in the manifests (create nexus-secrets out of band)")

    # 0. Everything lives in the nexus namespace (an overlay's own resources do NOT inherit the
    #    base's `namespace:` - the kind deps once landed in "default" and nothing could reach them).
    for obj in items:
        if obj["kind"] != "Namespace" and obj["metadata"].get("namespace") != "nexus":
            err(obj, f'namespace is {obj["metadata"].get("namespace")!r}, must be "nexus"')

    for obj in items:
        spec = pod_spec(obj)
        if spec is None:
            continue
        # 2. Least privilege: no Kubernetes API token in the pods.
        if spec.get("automountServiceAccountToken") is not False:
            err(obj, "automountServiceAccountToken must be false")
        pod_sc = spec.get("securityContext", {})
        if pod_sc.get("runAsNonRoot") is not True:
            err(obj, "pod securityContext.runAsNonRoot must be true")
        if pod_sc.get("seccompProfile", {}).get("type") != "RuntimeDefault":
            err(obj, "pod seccompProfile must be RuntimeDefault")
        init = [(c, True) for c in spec.get("initContainers", [])]
        for c, is_init in init + [(c, False) for c in spec.get("containers", [])]:
            name = f'container {c["name"]}'
            sc = c.get("securityContext", {})
            if sc.get("allowPrivilegeEscalation") is not False:
                err(obj, f"{name}: allowPrivilegeEscalation must be false")
            if sc.get("readOnlyRootFilesystem") is not True:
                err(obj, f"{name}: readOnlyRootFilesystem must be true")
            if "ALL" not in sc.get("capabilities", {}).get("drop", []):
                err(obj, f"{name}: capabilities must drop ALL")
            res = c.get("resources", {})
            for field in ("cpu", "memory"):
                if field not in res.get("requests", {}):
                    err(obj, f"{name}: resources.requests.{field} is required (scheduling, HPA)")
            if "memory" not in res.get("limits", {}):
                err(obj, f"{name}: resources.limits.memory is required")
            if not is_init and obj["kind"] != "Job":
                for probe in ("readinessProbe", "livenessProbe"):
                    if probe not in c:
                        err(obj, f"{name}: {probe} is required")
            image = c.get("image", "")
            if image.endswith(":latest") or (":" not in image.split("/")[-1] and "@" not in image):
                err(obj, f"{name}: image {image!r} has no explicit tag or digest")
            if overlay == "production" and "@sha256:" not in image:
                err(obj, f"{name}: production images must be pinned by DIGEST (ADR-061), got {image!r}")
            # 3. No secret as a literal env value (it would be in git and in `kubectl get -o yaml`).
            for env in c.get("env", []):
                if SECRET_NAME.search(env["name"]) and "value" in env:
                    err(obj, f"{name}: {env['name']} must come from a Secret (valueFrom), not a literal")

    # 4. Zero-downtime rollouts for the serving roles; the HPA owns their replica count.
    for name in ("nexus-api", "nexus-web", "nexus-worker"):
        dep = by_kind.get("Deployment", {}).get(name)
        if dep is None:
            errors.append(f"Deployment/{name}: missing")
            continue
        rolling = dep["spec"].get("strategy", {}).get("rollingUpdate", {})
        if str(rolling.get("maxUnavailable")) != "0":
            err(dep, "rollingUpdate.maxUnavailable must be 0 (never below capacity during a rollout)")
        if name != "nexus-worker":
            if name not in by_kind.get("HorizontalPodAutoscaler", {}):
                err(dep, "needs a HorizontalPodAutoscaler")
            elif by_kind["HorizontalPodAutoscaler"][name]["spec"].get("minReplicas", 1) < 2:
                err(dep, "HPA minReplicas must be >= 2 (one pod is not highly available)")
            if name not in by_kind.get("PodDisruptionBudget", {}):
                err(dep, "needs a PodDisruptionBudget")

    # 5. More than one process -> realtime/cache/rate limits through Redis (ADR-032/033/036).
    config = by_kind.get("ConfigMap", {}).get("nexus-config")
    if config is None:
        errors.append("ConfigMap/nexus-config: missing")
    else:
        data = config.get("data", {})
        if data.get("NEXUS_REALTIME_FANOUT") != "redis":
            err(config, "NEXUS_REALTIME_FANOUT must be redis: api replicas + worker are several processes")
        for key, value in data.items():
            if "REPLACE" in value:
                err(config, f"{key} still has a placeholder ({value!r}): the overlay must set it")
        if not data.get("NEXUS_TRUSTED_PROXIES"):
            err(config, "NEXUS_TRUSTED_PROXIES must be set (the web BFF forwards the client address)")
        # In any order or mix: dev and test also switch off the data store check (ADR-072).
        profiles = {p.strip() for p in data.get("SPRING_PROFILES_ACTIVE", "").split(",")} - {""}
        if not profiles or profiles & {"dev", "test"}:
            err(config, "SPRING_PROFILES_ACTIVE must not be dev/test (the dev JWT secret would be accepted)")
        # Only there. Anywhere else (another ConfigMap, env, arguments, JAVA_TOOL_OPTIONS, JSON), it
        # could replace the value checked above. PROFILES matches every spelling Spring accepts.
        for obj in items:
            rest = {k: v for k, v in obj.get("data", {}).items()
                    if not (obj is config and k == "SPRING_PROFILES_ACTIVE")}
            if PROFILES.search(json.dumps(rest)) or PROFILES.search(json.dumps(pod_spec(obj) or {})):
                err(obj, "Spring profiles may only be set by SPRING_PROFILES_ACTIVE in nexus-config")

        # 5b. Verified TLS to PostgreSQL and Redis, with passwords (ADR-072, threat model R2). The API
        # refuses to start otherwise, so nothing may switch that check off outside the kind cluster.
        if overlay != "kind":
            for obj in items:
                if (UNPROTECTED.search(json.dumps(obj.get("data", {})))
                        or UNPROTECTED.search(json.dumps(pod_spec(obj) or {}))):
                    err(obj, "must not allow unprotected data stores")
            if "sslmode=verify-full" not in data.get("SPRING_DATASOURCE_URL", ""):
                err(config, "SPRING_DATASOURCE_URL must use sslmode=verify-full")
            if data.get("NEXUS_REDIS_TLS") != "true":
                err(config, "NEXUS_REDIS_TLS must be true")
            for name in ("nexus-api", "nexus-worker"):
                env = by_kind["Deployment"][name]["spec"]["template"]["spec"]["containers"][0].get("env", [])
                secret = next((e.get("valueFrom", {}).get("secretKeyRef") for e in env
                               if e["name"] == "NEXUS_REDIS_PASSWORD"), None)
                if not secret:
                    errors.append(f"Deployment/{name}: NEXUS_REDIS_PASSWORD must come from a Secret")

    # 6. Deny-by-default network: it is what makes trusting the pod network for XFF safe.
    policies = by_kind.get("NetworkPolicy", {})
    deny = policies.get("default-deny-ingress")
    if deny is None or deny["spec"].get("podSelector") not in ({}, None) or deny["spec"].get("ingress"):
        errors.append("NetworkPolicy/default-deny-ingress: must select every pod and allow nothing")
    for name in ("nexus-api", "nexus-web"):
        if name not in policies:
            errors.append(f"NetworkPolicy/{name}: missing")
    if "INGRESS_NAMESPACE" in json.dumps(policies):
        errors.append("NetworkPolicy: the overlay must set the ingress controller's namespace")
    for obj in by_kind.get("Ingress", {}).values():
        # ADR-066 (chaos F3): a lost pod must cost a request at most a 1 s connect, then the retry.
        timeout = obj["metadata"].get("annotations", {}).get("nginx.ingress.kubernetes.io/proxy-connect-timeout")
        if timeout != "1":
            err(obj, "proxy-connect-timeout must be \"1\" (seconds): a lost pod blackholes connects (ADR-066)")
        for rule in obj["spec"].get("rules", []):
            if "REPLACE" in rule.get("host", ""):
                err(obj, f"host {rule['host']!r} is a placeholder")

    # 7. The namespace enforces the restricted Pod Security Standard.
    ns = by_kind.get("Namespace", {}).get("nexus")
    if ns is None or ns["metadata"].get("labels", {}).get("pod-security.kubernetes.io/enforce") != "restricted":
        errors.append("Namespace/nexus: must enforce pod-security restricted")
    return errors


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--overlay", required=True)
    args = parser.parse_args()
    items = objects(json.load(sys.stdin))
    errors = check(items, args.overlay)
    for line in errors:
        print("POLICY " + line)
    print(f"policy[{args.overlay}]: {len(items)} objects, {len(errors)} violations")
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()

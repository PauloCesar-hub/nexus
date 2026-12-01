# ADR-072 - PostgreSQL and Redis need verified TLS and a password, or Nexus does not start

**Status:** Accepted
**Date:** 2026-11-30

## Context

Threat model R2: nothing here set a Redis password, or TLS for Redis, and nothing checked either
store. The example overlay had `sslmode=verify-full`, but no authority to verify with. Anyone on the
network path could read or change every tenant's data. Anyone who reached Redis could forge
activity signals, change rate limits and evict cache entries.

The owner approved step 1: production settings and the check. Their local machine does not change.

## Decision

- **Secure by default.** `DataStoreTransportGuard` refuses to start unless PostgreSQL uses
  `sslmode=verify-full` with a real password, and Redis (if used) has TLS and a password. This does
  not depend on a profile's name. A list of "production" profiles would fail open for a new name.
- **It runs before any bean exists** (a `BeanFactoryPostProcessor`). Flyway and the pool connect
  during startup, so a later check would come after the password had been sent.
- **Two exceptions:** pure `dev`/`test` profiles (as in `JwtSecretGuard`, ADR-009), and
  `NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true` for local stacks and labs, which logs a warning.
  `policy.py` refuses that setting in the production manifests, and requires TLS and the
  Redis password from a Secret there. It recognizes every spelling Spring accepts, in ConfigMaps
  and pod specs. In both overlays, profiles may only be set in `nexus-config`, and never include
  `dev` or `test`. It cannot see Secrets, which are created outside the repository.
- **`verify-full`, never `require`.** `require` encrypts, but accepts any certificate, so anyone in
  the middle can read everything. Parameters that replace the driver's checks are refused, and so is
  any other `sslmode` value, because the driver uses the last one.
- **Messages name settings and never show values:** a JDBC URL can contain a password.
- **A private authority is mounted from a ConfigMap** into the api and the worker only. PostgreSQL
  gets it as `sslrootcert`, and Redis as a Spring SSL bundle.

### A bug this found
The rate limiters have their own Redis connection (ADR-066). It copied "use TLS" from the shared
connection, but not the authorities that one trusts. With a private authority, that connection
failed its TLS handshake. The limits would have silently fallen back to counting per instance
(ADR-036). `RateLimitRedis` now copies the SSL options. The test failed before the fix.

## Consequences
- **This breaks existing deployments on purpose.** One without TLS or passwords stops starting after
  this upgrade. Set up the servers, the authority and the settings first. With rolling updates, the
  old pods keep running while the new ones fail.
- **The check reads settings, not the network.** The drivers enforce the rest on each connection.
- **It knows today's settings.** A new way to configure a data source or Redis must be added to it.
- **The rest of the limits** are in [data-stores.md](../operations/data-stores.md#not-covered).
  RabbitMQ is the main one.

## Verification
- `DataStoreTransportGuardTest` (39 cases): every weak `sslmode`, repeated and encoded parameters,
  each of the three JDBC URL settings, passwords, each use of Redis, profiles, the opt-out, no value in the
  message, and, with the real `application.yml`, no bean created before the refusal.
- `PostgresTransportSecurityIntegrationTest` and `RedisTransportSecurityIntegrationTest` use real
  TLS servers with a private authority. They refuse an untrusted certificate, another host name, a
  server without TLS and a wrong password, and Redis also refuses an empty password. The Redis
  tests check BOTH connections. The PostgreSQL tests have controls that prove each server works
  without the one protection under test.
- **The packaged API with the production variable names,** run once by hand on throwaway TLS
  servers: it became ready, registration and login worked, both pooled connections were encrypted
  according to PostgreSQL, the rate limiter wrote to Redis over TLS, and no password was in the log.
  With an unprotected URL it exited with no table created and no connection attempt in the log.
- **Mutation testing: 4 of 4 caught** (a check that runs after beans exist, a later `sslmode`
  ignored, a mixed profile exempt, any `sslfactory` accepted).

**On kind, 2026-12-01** (arm64, images built from 14b41c6):
- **`kind-e2e.sh` passed all 177 checks** (19 on the cluster and 158 in the browser), and again after
  the policy change below. The kind cluster opts out of this protection, so this run does NOT
  prove TLS on Kubernetes. The production overlay was validated by the API server, not deployed.
- **The policy had gaps.** It accepted 8 production configurations that could switch the check off: the
  opt-out spelled with hyphens (as an argument, in `JAVA_TOOL_OPTIONS` or in JSON), `dev` and `test`
  in another order or with spaces, and profiles set in another place. The manifests had none of
  them. Now it refuses all 17 bad configurations tried, and accepts both real overlays. Those 17 are
  not an automated test.
- **The image, with the production ConfigMap,** no network and a read-only file system. It refused a
  weaker `sslmode`, no Redis TLS, no Redis password and the public database password. With
  every setting right, it got past the check and failed only when it tried to connect. No password
  used in the test was in the logs.

**Not tested:** the production overlay deployed with real TLS servers on Kubernetes, a managed cloud database or cache, replacing an authority on a running system, and
a public authority (the guard test covers only its setting).

# Protecting PostgreSQL and Redis (ADR-072)

Outside pure `dev`/`test` profiles, **the API and the worker refuse to start** unless both have a
password and VERIFIED TLS. The check runs before any connection is opened. Its message names each
wrong setting and never shows a value.

| Store | Required |
|---|---|
| PostgreSQL | `sslmode=verify-full` in the JDBC URL (Flyway uses the same URL by default), and a password that is not empty or the public `nexus_local_dev` |
| Redis, if realtime, the cache or the rate limits use it | `NEXUS_REDIS_TLS=true` and `NEXUS_REDIS_PASSWORD` |

These are refused too, because they can get around the checks: a second `sslmode` with another value,
an `sslfactory` other than `org.postgresql.ssl.DefaultJavaSSLFactory`, `sslhostnameverifier`,
`socketFactory` or `service` in a JDBC URL, a JNDI data source, and `spring.data.redis.url`.

## Which authority signed the certificates?

**A private authority** (common for managed databases): give its certificate to both clients.

```
SPRING_DATASOURCE_URL=jdbc:postgresql://<host>:5432/nexus?sslmode=verify-full&sslrootcert=/etc/nexus/ca/ca.crt
NEXUS_REDIS_TLS=true
SPRING_DATA_REDIS_SSL_BUNDLE=datastores
SPRING_SSL_BUNDLE_PEM_DATASTORES_TRUSTSTORE_CERTIFICATE=file:/etc/nexus/ca/ca.crt
```

**A public authority:** for PostgreSQL, use
`?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory`. Without that factory,
the driver looks for a CA file and does not use the JVM's authorities. Redis needs only
`NEXUS_REDIS_TLS=true`.

The certificate must contain the host name that Nexus connects to, as a subject alternative name.

## Kubernetes

The production overlay already has these settings, with example addresses. Create the rest out of
band. The authority's certificate is public, so it goes in a ConfigMap:

```bash
kubectl -n nexus create configmap nexus-datastore-ca --from-file=ca.crt=<the authority's certificate>
```

`nexus-secrets` also needs `NEXUS_REDIS_PASSWORD` (see the
[Kubernetes README](../../infrastructure/kubernetes/README.md)). Without the ConfigMap or the key,
the pods do not start. The web pods get neither.

**If the databases use different authorities,** put all their certificates in `ca.crt`. **To replace
an authority,** add the new certificate next to the old one, restart the pods, change the servers'
certificates, and only then remove the old one.

## Local stacks and labs

`NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true` starts Nexus anyway and logs a warning. Docker Compose,
`scripts/local-run.sh`, the kind cluster and the labs in `tests/` set it. **Never use it with real
data.** `policy.py` refuses it in the production manifests, but it cannot see Secrets: never put it, or a
Spring profile, in one.

## Not covered

- **The servers themselves.** Nexus always uses TLS, but it cannot make the server refuse other
  clients without it. Turn that on in the server (`hostssl` rules in `pg_hba.conf`, or the
  provider's option, and no plain-text Redis port).
- **RabbitMQ** (off by default), SMTP, Mimir, Ollama and telemetry. SMTP has its own TLS settings
  (ADR-019). Nothing at startup checks any of them.
- **One Redis user with access to everything.** Nexus does not use Redis ACLs.
- **Encryption at rest, and changing passwords without a restart.**

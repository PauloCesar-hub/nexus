# Container images (ROADMAP 12.2, ADR-061)

There are two images, both on GHCR:

| Image | Built from | Runs |
|---|---|---|
| `ghcr.io/<owner>/nexus-api` | `apps/api/Dockerfile` | `java -jar` as user `nexus`. Roles are set by `NEXUS_RUNTIME_ROLES`: api, worker or both. |
| `ghcr.io/<owner>/nexus-web` | `apps/web/Dockerfile` | `node server.mjs` as uid 1000, on the Next standalone bundle. |

## How an image gets published

1. CI runs these jobs on every PR and every push:
   - `Build` builds and scans the API image;
   - `Web image` builds and scans the web image.

   Both use `.github/actions/scan-image`.

   **Gates.** The build fails on either of these:
   - a fixable HIGH/CRITICAL in OS packages or libraries;
   - a HIGH/CRITICAL Dockerfile misconfiguration.

   **Reports.** The scan report and a CycloneDX SBOM are kept as the artifact
   `scan-<image>`.
2. **On a push to develop or main only:**
   - Each scanned image is saved as a one-day artifact (`image-<name>`).
   - `Publish images` loads those exact bytes and pushes them as `sha-<commit>`
     and `<branch>`. It never rebuilds, and it is the only job with
     `packages: write`.
3. `Publish images` writes the release manifest:
   - the artifact `release-manifest` (`release.json`);
   - the same content in the job summary.

   ```json
   { "commit": "<sha>",
     "nexus-api": "ghcr.io/<owner>/nexus-api@sha256:...",
     "nexus-web": "ghcr.io/<owner>/nexus-web@sha256:..." }
   ```

**Deploying:** `infrastructure/kubernetes/test/set-release.sh release.json` pins these
digests in the production overlay (ADR-062, `infrastructure/kubernetes/README.md`).
`Publish images` needs the "Kubernetes (kind)" job: only images that deployed and passed
the e2e on a cluster are published.

**Deploy by digest, never by tag.** `develop` and `main` are moving tags, and
`sha-*` tags can be overwritten. Only the digest names the bytes that were
scanned.

## Running the images

### Web

| Variable | Purpose |
|---|---|
| `NEXUS_API_URL` | **Required.** The API origin (ADR-057). |
| `PORT` | Default 3000. |
| `NEXUS_WEB_BEHIND_PROXY=true` | Only behind a reverse proxy that sets X-Forwarded-For. |

### API

Use the same variables as `docker-compose.yml`. `NEXUS_JWT_SECRET` is
required: without it the API refuses to boot (ADR-009).

- **Behind the web BFF:** `NEXUS_FORWARD_HEADERS=native` and
  `NEXUS_TRUSTED_PROXIES=<web address regex>` (ADR-056).
- **Probes:** `/actuator/health/liveness` and `/actuator/health/readiness`.
  These groups do NOT include mail. The aggregate `/actuator/health` is DOWN
  when there is no SMTP server, even though the API is serving.

### Local end-to-end check of both images

This is what 12.2 was verified with. It uses throwaway containers only, never
the compose database.

```bash
docker build -t nexus-api:e2e apps/api && docker build -t nexus-web:e2e apps/web
docker network create --subnet 172.31.77.0/24 nx-e2e
docker run -d --name nx-e2e-pg --network nx-e2e -e POSTGRES_DB=nexus -e POSTGRES_USER=nexus \
  -e POSTGRES_PASSWORD=e2e_only pgvector/pgvector:0.8.1-pg16
docker run -d --name nx-e2e-api --network nx-e2e --ip 172.31.77.10 -p 127.0.0.1:18080:8080 \
  -e SPRING_DATASOURCE_URL=jdbc:postgresql://nx-e2e-pg:5432/nexus -e SPRING_DATASOURCE_PASSWORD=e2e_only \
  -e NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true \
  -e NEXUS_JWT_SECRET=$(openssl rand -hex 32) -e NEXUS_FORWARD_HEADERS=native \
  -e 'NEXUS_TRUSTED_PROXIES=172\.31\.77\.20' nexus-api:e2e
docker run -d --name nx-e2e-web --network nx-e2e --ip 172.31.77.20 -p 127.0.0.1:13000:3000 \
  -e NEXUS_API_URL=http://nx-e2e-api:8080 nexus-web:e2e
cd apps/web && NEXUS_E2E_WEB=http://127.0.0.1:13000 NEXUS_E2E_API=http://127.0.0.1:18080 npm run e2e
docker rm -f nx-e2e-web nx-e2e-api nx-e2e-pg && docker network rm nx-e2e
```

The auth rate limits are in memory. Reruns within an hour hit the
registration limit (10 per hour per IP), so run `docker restart nx-e2e-api`
between runs.

## Pulling locally

The packages are private:

```bash
gh auth token | docker login ghcr.io -u <you> --password-stdin
```

The token needs `read:packages`. Add it with
`gh auth refresh -s read:packages`.

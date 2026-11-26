# ADR-061 - Image publishing: scanned bytes to GHCR, pinned by digest

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 12.2: "Docker image build in CI -> registry -> deploy". Before this ADR:
- CI built the API image on every run and scanned it (ADR-059), then threw it
  away.
- The web BFF (ADR-057) had no image at all.
- No deploy target exists yet. Kubernetes is 12.3 and Terraform 12.4.

Three facts shaped the design:
- **The build is not reproducible.** The API image runs `apk upgrade`, and the
  web image runs `npm ci`. Rebuilding "the same commit" in a publish step can
  produce bytes that no scan has seen.
- **CI runs code from the commit.** Maven plugins, npm scripts and tests all
  execute it. A job that can write to the registry must not run that code.
- **The repository is private, on a personal plan.** GitHub artifact
  attestations (signed SLSA provenance) need GitHub Enterprise Cloud for
  private repositories.

## Decision

- **Registry: GHCR.** The images are `ghcr.io/<owner>/nexus-api` and
  `ghcr.io/<owner>/nexus-web`.
  - Pushes use the workflow's `GITHUB_TOKEN`. No long-lived registry secret
    exists.
  - The `org.opencontainers.image.source` label links each package to this
    repository, and that link is what grants the token write access.
- **Scan once, ship those bytes.** A local composite action
  (`.github/actions/scan-image`) builds one image and runs the gates. These are
  the same ADR-059 gates, now applied to the web image too:
  - Trivy image scan, gating on fixable HIGH/CRITICAL;
  - Dockerfile config scan, gating on HIGH/CRITICAL;
  - a JSON report and a CycloneDX SBOM, kept as artifacts.

  On a push, the action also saves the scanned image with `docker save` and
  uploads it as a one-day artifact. The `publish` job loads exactly those
  tarballs. It never rebuilds.
- **Least privilege.**
  - The whole workflow defaults to `permissions: contents: read`.
  - Only `publish` gets `packages: write`.
  - `publish` runs only on `push` to develop/main, never on a pull request.
  - `publish` executes no code from the commit: it only downloads, loads, tags
    and pushes.
- **Tags and digests.**
  - Each image is tagged `sha-<commit>`, which is immutable by convention, and
    with the branch name (`develop`, `main`), which moves.
  - There is no `latest`.
  - `publish` writes `release.json` (`{commit, nexus-api, nexus-web}` with
    `name@sha256:...`) as an artifact and in the job summary.

  **A deploy references the digest, never a tag.** A tag can be re-pointed; a
  digest names the bytes that were scanned.
- **Web image.**
  - It uses Next's `output: "standalone"`: the traced server files plus only
    the `node_modules` the server loads. That is 38 MB of dependencies instead
    of 332 MB, and the image is 294 MB instead of 749 MB.
  - `server.mjs` still owns X-Forwarded-For (ADR-057). In production it runs
    with the config resolved at build time (`.next/required-server-files.json`),
    so the runtime needs no compiler for `next.config.ts`.
  - Next's generated `server.js` would serve without the XFF fix, so it is
    deleted.
  - npm, npx, corepack and yarn are removed from the runtime image.
  - The app runs as the image's uid 1000. The application files are root-owned
    and read-only to that user.
- **Deploy** consumes `release.json`. The target (Kubernetes manifests, 12.3)
  does not exist yet, so this ADR stops at the registry. Promotion means
  deploying the digests of a given `release.json`. Nothing is rebuilt between
  develop and main.

## Rejected

- **Rebuild in the publish job.** That job would push unscanned bytes (see
  Context).
- **Push from the build job.** The build job runs the commit's code, and in
  that design it would hold `packages: write`.
- **`latest`, and deploying by tag.** A tag says nothing about which bytes run.
- **Signed provenance (attest-build-provenance) or cosign.**
  - Attestations are unavailable for private repositories on this plan.
  - cosign keyless needs a public transparency log entry, which would publish
    the repository and image names.
  - Revisit when the repository moves to an Enterprise plan or becomes public.
    The SBOM and the scan report are kept per run meanwhile.
- **Docker Hub or ECR now.** Docker Hub would need a long-lived secret. ECR
  belongs with the AWS account decision (12.4). GHCR is the default until
  then, and moving means re-tagging the same digests.

## Consequences

- Every push to develop or main publishes two images, about 400 MB together.
  Untagged versions of a private package count against the GitHub Packages
  storage quota. A retention policy (prune `sha-*` older than N days, keep
  anything a release references) is a follow-up once deploys exist.
- An image is published only if all of these passed: unit tests, integration
  tests, OWASP, the secret scan and both Trivy gates. Merge commits on main
  publish main's own scanned bytes. Pinning the exact develop digests across a
  release is a 12.3 concern.
- `concurrency: cancel-in-progress` can cancel a publish when a newer push
  arrives. The branch tag then points at the newer commit, and the older
  `sha-` tag may be missing. That is acceptable, because nothing deploys a
  commit that was superseded before it published.

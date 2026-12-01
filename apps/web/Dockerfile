# syntax=docker/dockerfile:1
# Web BFF image (ADR-057, ADR-061). Base images pinned by digest (ADR-059); Dependabot refreshes them.

FROM node:24-alpine@sha256:116b800c3754b440ee0aa3ed2f20f5bf3d99a554bfd9adeea09ea8017f6e85f5 AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ENV NEXT_TELEMETRY_DISABLED=1
RUN npm run build

FROM node:24-alpine@sha256:116b800c3754b440ee0aa3ed2f20f5bf3d99a554bfd9adeea09ea8017f6e85f5
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3000 HOSTNAME=0.0.0.0
WORKDIR /app
# Package managers (npm, npx, corepack, yarn) are not needed to run the server and carry their
# own CVEs: removed.
RUN apk upgrade --no-cache libssl3 libcrypto3 \
    && rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* \
           /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack /usr/local/bin/yarn /usr/local/bin/yarnpkg
# The standalone bundle (output: "standalone"): the server's traced files and ONLY the
# node_modules it loads - no compiler, linter or test tool. server.mjs runs it with the
# config resolved at build time (ADR-061).
COPY --from=build --chown=root:root /app/.next/standalone ./
COPY --from=build --chown=root:root /app/.next/static ./.next/static
COPY --chown=root:root server.mjs ./
COPY --chown=root:root server ./server
# Next's generated server.js would serve WITHOUT the X-Forwarded-For fix: not shipped.
RUN rm /app/server.js
# The image's own "node" user; numeric so Kubernetes' runAsNonRoot can verify it (ADR-062).
# The application files stay root-owned and read-only to it.
USER 1000:1000
EXPOSE 3000
# server.mjs, not "next start": it owns X-Forwarded-For (ADR-057).
CMD ["node", "server.mjs"]

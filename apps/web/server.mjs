// Entry server for the web BFF (ADR-057). A thin wrapper around Next.js for ONE reason:
// to make X-Forwarded-For truthful before the app reads it (see server/client-address.mjs).
import { existsSync, readFileSync } from "node:fs";
import { createServer } from "node:http";
import next from "next";
import { clientAddressFor } from "./server/client-address.mjs";

const dev = process.env.NODE_ENV !== "production";
const port = Number.parseInt(process.env.PORT ?? "3000", 10);
const hostname = process.env.HOSTNAME ?? "0.0.0.0";
const behindProxy = process.env.NEXUS_WEB_BEHIND_PROXY === "true";

// Production: run with the config RESOLVED at build time (ADR-061). The image ships the traced
// standalone bundle, which has no compiler to load next.config.ts - and the build's config is
// the one that was tested, not whatever a file next to the server says.
const buildConfig = ".next/required-server-files.json";
if (!dev && existsSync(buildConfig)) {
  process.env.__NEXT_PRIVATE_STANDALONE_CONFIG = JSON.stringify(JSON.parse(readFileSync(buildConfig, "utf8")).config);
}

const app = next({ dev, hostname, port });
const handle = app.getRequestHandler();

await app.prepare();
createServer((req, res) => {
  // Kubernetes probes (ADR-062). Answered before Next: this server listens only after
  // app.prepare(), so answering at all means Next is ready. Never checks the API.
  if (req.url === "/healthz") {
    res.writeHead(200, { "Content-Type": "text/plain", "Cache-Control": "no-store" });
    res.end("ok");
    return;
  }
  const client = clientAddressFor(req.socket.remoteAddress, req.headers["x-forwarded-for"], behindProxy);
  if (client) {
    req.headers["x-forwarded-for"] = client;   // replaced, never appended to what the client sent
  } else {
    delete req.headers["x-forwarded-for"];
  }
  delete req.headers["x-real-ip"];
  handle(req, res);
}).listen(port, hostname, () => {
  console.log(`> nexus-web on http://${hostname}:${port} (${dev ? "development" : "production"}${behindProxy ? ", behind a proxy" : ""})`);
});

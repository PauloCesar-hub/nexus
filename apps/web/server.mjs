// Entry server for the web BFF (ADR-057). A thin wrapper around Next.js for ONE reason:
// to make X-Forwarded-For truthful before the app reads it (see server/client-address.mjs).
import { createServer } from "node:http";
import next from "next";
import { clientAddressFor } from "./server/client-address.mjs";

const dev = process.env.NODE_ENV !== "production";
const port = Number.parseInt(process.env.PORT ?? "3000", 10);
const hostname = process.env.HOSTNAME ?? "0.0.0.0";
const behindProxy = process.env.NEXUS_WEB_BEHIND_PROXY === "true";

const app = next({ dev, hostname, port });
const handle = app.getRequestHandler();

await app.prepare();
createServer((req, res) => {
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

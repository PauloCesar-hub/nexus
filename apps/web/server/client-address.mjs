/**
 * Who the client is, decided by OUR entry server before Next.js sees the request (ADR-057).
 *
 * `next start` passes a client-supplied X-Forwarded-For through untouched (verified on 16.4.6),
 * so the header cannot be trusted as Next.js hands it to the app. server.mjs replaces it with
 * the value returned here, so everything after it can rely on ONE truthful address:
 *
 * - default: the TCP peer of this server (the browser, or whatever connects directly);
 * - behindProxy: the rightmost entry of the incoming header, i.e. what the reverse proxy in
 *   front of us appended. Only safe when this server is reachable ONLY through that proxy.
 *
 * Returns an IP literal, or null (the header is then removed).
 */
export function clientAddressFor(socketAddress, forwardedFor, behindProxy) {
  let candidate = socketAddress;
  if (behindProxy) {
    const header = Array.isArray(forwardedFor) ? forwardedFor.join(",") : forwardedFor;
    const entries = (header ?? "").split(",").map((part) => part.trim()).filter(Boolean);
    candidate = entries.at(-1);
  }
  return normalise(candidate);
}

function normalise(address) {
  if (typeof address !== "string") return null;
  const mapped = /^::ffff:(\d{1,3}(?:\.\d{1,3}){3})$/i.exec(address);
  const value = mapped ? mapped[1] : address;
  return /^[0-9a-fA-F:.]{2,45}$/.test(value) ? value : null;
}

/**
 * Pure helpers about tokens (no Next.js imports: unit-tested directly).
 */

/** Seconds since the epoch at which a JWT expires, read WITHOUT verifying it - only to schedule a refresh. */
export function jwtExpiry(token: string | undefined): number | null {
  if (!token) return null;
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  try {
    const payload = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8"));
    return typeof payload.exp === "number" ? payload.exp : null;
  } catch {
    return null;
  }
}

/** True when the access token is missing, unreadable or expires within {@code marginSeconds}. */
export function needsRefresh(accessToken: string | undefined, nowSeconds: number, marginSeconds = 30): boolean {
  const exp = jwtExpiry(accessToken);
  return exp === null || exp - nowSeconds <= marginSeconds;
}

/**
 * A relative, same-site path to go back to after login - anything else (absolute URLs,
 * protocol-relative "//host", backslashes) becomes "/dashboard". Prevents open redirects.
 */
export function safeNext(next: unknown): string {
  const base = "https://nexus.invalid";
  if (typeof next !== "string" || !next.startsWith("/") || next.startsWith("//")
      || next.includes("\\") || next.length > 512
      || [...next].some((char) => char.charCodeAt(0) < 32 || char.charCodeAt(0) === 127)) {
    return "/dashboard";
  }
  const url = new URL(next, base);
  if (url.origin !== base || url.pathname.startsWith("//")) {
    return "/dashboard";
  }
  return url.pathname + url.search + url.hash;
}

/**
 * Pages that work without a session: exact paths only, like the API's PublicEndpoints. Everything
 * else goes to /login. Account links (ADR-019) are opened by people who cannot sign in.
 */
const PUBLIC_PAGES = new Set(["/login", "/register", "/verify-email", "/forgot-password", "/reset-password"]);

export function isPublicPage(pathname: string): boolean {
  return PUBLIC_PAGES.has(pathname);
}

/** The one client address the BFF forwards (ADR-056/057): the rightmost entry, i.e. what OUR server saw. */
export function clientAddress(forwardedFor: string | null): string | null {
  if (!forwardedFor) return null;
  const parts = forwardedFor.split(",").map((p) => p.trim()).filter(Boolean);
  const last = parts.at(-1);
  // IP literals only (v4 or v6); anything else is dropped rather than forwarded.
  return last && /^[0-9a-fA-F:.]{2,45}$/.test(last) ? last : null;
}

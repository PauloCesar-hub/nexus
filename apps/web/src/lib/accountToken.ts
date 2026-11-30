/** A single-use account token (ADR-019): 256 bits, base64url. */
const TOKEN = /^[A-Za-z0-9_-]{43}$/;

export function isAccountToken(value: unknown): value is string {
  return typeof value === "string" && TOKEN.test(value);
}

/** The token in a link's fragment ("#token=..."), or null. The fragment is never sent to a server. */
export function tokenFromHash(hash: string): string | null {
  const token = new URLSearchParams(hash.replace(/^#/, "")).get("token");
  return isAccountToken(token) ? token : null;
}

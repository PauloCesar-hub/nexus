import "server-only";

/**
 * Server-side configuration (ADR-057). The API's address comes from the environment ONLY -
 * never from a request - so a token can never be sent anywhere else.
 */
function apiOrigin(): string {
  const raw = process.env.NEXUS_API_URL ?? "http://localhost:8080";
  const url = new URL(raw);
  if (url.protocol !== "http:" && url.protocol !== "https:") {
    throw new Error("NEXUS_API_URL must be an http(s) URL");
  }
  return url.origin;
}

export const config = {
  apiOrigin: apiOrigin(),
  /** Secure cookies everywhere except plain-http local development. */
  secureCookies: process.env.NEXUS_WEB_INSECURE_COOKIES !== "true",
  /** One deadline for every call to the API. */
  apiTimeoutMs: 10_000,
  /** Except the assistant: its model can take minutes (the API has its own deadlines, ADR-049). */
  assistantTimeoutMs: 180_000,
};

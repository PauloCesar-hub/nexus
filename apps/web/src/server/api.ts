import "server-only";
import createClient from "openapi-fetch";
import type { paths } from "@/api/schema";
import { config } from "./config";

/**
 * A typed client for the Nexus API (generated from docs/api/openapi.json, ROADMAP 11.2),
 * bound to ONE caller. Server-side only: the token never reaches the browser (ADR-057).
 *
 * - the destination is fixed by configuration; paths come from the typed operations;
 * - redirects are refused (a redirect could carry the token elsewhere);
 * - every call has a deadline (longer only for the assistant, whose model is slow);
 * - the client's address is forwarded as ONE value (ADR-056): the API trusts it only
 *   from this server's address (NEXUS_TRUSTED_PROXIES).
 */
export function nexusApi(accessToken: string | null, clientIp: string | null, timeoutMs = config.apiTimeoutMs) {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
  if (clientIp) headers["X-Forwarded-For"] = clientIp;
  return createClient<paths>({
    baseUrl: config.apiOrigin,
    headers,
    fetch: (request: Request) =>
      fetch(request, { redirect: "error", signal: AbortSignal.timeout(timeoutMs), cache: "no-store" }),
  });
}

export type Api = ReturnType<typeof nexusApi>;

import "server-only";
import { cookies, headers } from "next/headers";
import { redirect } from "next/navigation";
import { config } from "./config";
import { nexusApi } from "./api";
import type { TokenPair } from "./refresh";
import { clientAddress } from "./tokens";

/** httpOnly cookies: JavaScript in the page can never read them (ADR-057). */
export const ACCESS_COOKIE = "nx_at";
export const REFRESH_COOKIE = "nx_rt";
/**
 * A random id for this browser's session that, unlike the refresh token, never rotates. Not a
 * credential: it only keys per-browser bounds (the realtime stream limit, ADR-058), which must not
 * reset on every refresh.
 */
export const BROWSER_COOKIE = "nx_sid";

export function newBrowserId(): string {
  return crypto.randomUUID();
}

export function cookieOptions(maxAgeSeconds: number) {
  return {
    httpOnly: true,
    secure: config.secureCookies,
    sameSite: "strict" as const,
    path: "/",
    maxAge: Math.max(0, Math.floor(maxAgeSeconds)),
  };
}

export async function requestClientIp(): Promise<string | null> {
  return clientAddress((await headers()).get("x-forwarded-for"));
}

/** Writes both cookies (Server Actions and Route Handlers only - pages cannot set cookies). */
export async function storeTokens(tokens: TokenPair): Promise<void> {
  const jar = await cookies();
  jar.set(ACCESS_COOKIE, tokens.accessToken, cookieOptions(tokens.expiresInSeconds));
  jar.set(REFRESH_COOKIE, tokens.refreshToken, cookieOptions(tokens.refreshExpiresInSeconds));
  jar.set(BROWSER_COOKIE, jar.get(BROWSER_COOKIE)?.value ?? newBrowserId(), cookieOptions(tokens.refreshExpiresInSeconds));
}

export async function clearTokens(): Promise<void> {
  const jar = await cookies();
  jar.delete(ACCESS_COOKIE);
  jar.delete(REFRESH_COOKIE);
  jar.delete(BROWSER_COOKIE);
}

/** The API client for the signed-in caller; no session = to the login page. */
export async function signedInApi() {
  const token = (await cookies()).get(ACCESS_COOKIE)?.value;
  if (!token) {
    redirect("/login");
  }
  return nexusApi(token, await requestClientIp());
}

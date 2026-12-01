import { NextResponse, type NextRequest } from "next/server";
import { config as server } from "@/server/config";
import { RefreshCoordinator, type RefreshOutcome } from "@/server/refresh";
import { clientAddress, isPublicPage, needsRefresh, safeNext } from "@/server/tokens";

/**
 * Runs before every page and Server Action (ADR-057). Server Components cannot set cookies,
 * so the session is renewed HERE, before rendering: an access token that is missing or about
 * to expire is refreshed (single-flight, ADR-020), the new cookies go to the browser AND to
 * this request's render. No session on a protected page = to /login.
 *
 * This is convenience, not the security boundary: the API checks every call itself.
 */
const ACCESS = "nx_at";
const REFRESH = "nx_rt";
const BROWSER = "nx_sid";   // stable per-browser key, see session.ts (BROWSER_COOKIE)

async function callRefresh(refreshToken: string, clientIp: string | null): Promise<RefreshOutcome> {
  const headers: Record<string, string> = { "Content-Type": "application/json", Accept: "application/json" };
  if (clientIp) headers["X-Forwarded-For"] = clientIp;
  const response = await fetch(`${server.apiOrigin}/auth/refresh`, {
    method: "POST",
    headers,
    body: JSON.stringify({ refreshToken }),
    redirect: "error",
    cache: "no-store",
    signal: AbortSignal.timeout(server.apiTimeoutMs),
  });
  if (!response.ok) {
    return { ok: false, status: response.status };
  }
  return { ok: true, tokens: await response.json() };
}

const coordinator = new RefreshCoordinator(callRefresh);

function cookie(maxAge: number) {
  return { httpOnly: true, secure: server.secureCookies, sameSite: "strict" as const, path: "/", maxAge };
}

function toLogin(request: NextRequest): NextResponse {
  const url = request.nextUrl.clone();
  url.pathname = "/login";
  url.search = "";
  url.searchParams.set("next", safeNext(request.nextUrl.pathname + request.nextUrl.search));
  return NextResponse.redirect(url);
}

export async function proxy(request: NextRequest) {
  const isPublic = isPublicPage(request.nextUrl.pathname);
  const access = request.cookies.get(ACCESS)?.value;
  const refresh = request.cookies.get(REFRESH)?.value;

  if (!needsRefresh(access, Date.now() / 1000)) {
    return NextResponse.next();
  }
  if (!refresh) {
    return isPublic ? NextResponse.next() : toLogin(request);
  }

  const outcome = await coordinator.refresh(refresh, clientAddress(request.headers.get("x-forwarded-for")));
  if (!outcome.ok) {
    // 401: the session is over (expired, revoked, reused) - forget it. Anything else (API down,
    // rate limited) is transient: keep the cookies, the page will show the error.
    const response = isPublic || outcome.status !== 401 ? NextResponse.next() : toLogin(request);
    if (outcome.status === 401) {
      response.cookies.delete(ACCESS);
      response.cookies.delete(REFRESH);
      response.cookies.delete(BROWSER);
    }
    return response;
  }

  const { accessToken, refreshToken, expiresInSeconds, refreshExpiresInSeconds } = outcome.tokens;
  request.cookies.set(ACCESS, accessToken);   // this request's render sees the new token
  request.cookies.set(REFRESH, refreshToken);
  const response = NextResponse.next({ request: { headers: request.headers } });
  response.cookies.set(ACCESS, accessToken, cookie(expiresInSeconds));
  response.cookies.set(REFRESH, refreshToken, cookie(refreshExpiresInSeconds));
  // Kept across rotations (a session from before this cookie existed gets one now).
  response.cookies.set(BROWSER, request.cookies.get(BROWSER)?.value ?? crypto.randomUUID(), cookie(refreshExpiresInSeconds));
  return response;
}

export const config = {
  // Pages and Server Actions; never static assets. Never the two paths that pages ask in the
  // background either (ADR-070): that must not renew the session. See each one's route.ts.
  matcher: ["/((?!notifications/count$|issues/[0-9a-fA-F-]+/comments$|_next/static|_next/image|favicon.ico|.*\\.(?:svg|png|ico|css|js)$).*)"],
};

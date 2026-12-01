import { cookies } from "next/headers";
import { nexusApi } from "@/server/api";
import { commentPage } from "@/server/comments";
import { ACCESS_COOKIE, requestClientIp } from "@/server/session";
import { isUuid } from "@/server/sse";

const refused = (status: number) => new Response(null, { status, headers: { "Cache-Control": "no-store" } });

/**
 * GET /issues/{id}/comments - one page of comments, for the open issue page to refresh itself in
 * the background. Read-only, with the caller's own access.
 *
 * Like /notifications/count (ADR-070), it NEVER renews the session: proxy.ts skips this path, and
 * nothing here writes a cookie. It is a route and not a Server Action because those run one at a
 * time, so a background read could hold up a save.
 */
export async function GET(request: Request, { params }: { params: Promise<{ id: string }> }): Promise<Response> {
  const { id } = await params;
  if (!isUuid(id)) return refused(404);
  const token = (await cookies()).get(ACCESS_COOKIE)?.value;
  if (!token) return refused(401);
  const cursor = new URL(request.url).searchParams.get("cursor") ?? undefined;
  const result = await commentPage(nexusApi(token, await requestClientIp()), id, cursor).catch(() => null);
  if (!result?.page) return refused(result && [400, 401, 404, 429].includes(result.status) ? result.status : 503);
  return Response.json(result.page, { headers: { "Cache-Control": "no-store" } });
}

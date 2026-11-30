import { cookies } from "next/headers";
import { parseUnread } from "@/lib/notifications";
import { nexusApi } from "@/server/api";
import { ACCESS_COOKIE, requestClientIp } from "@/server/session";

/**
 * GET /notifications/count - the caller's unread count, for the bell. One fixed, read-only API call.
 *
 * It NEVER renews the session: proxy.ts skips this exact path, and nothing here refreshes. The bell
 * asks in the background, and a forgotten tab must not keep someone signed in. Without a valid
 * access token it answers 401, until the person opens a page and proxy.ts renews the session.
 *
 * A route and not a Server Action: those run one at a time, so it could hold up a save.
 */
export async function GET(): Promise<Response> {
  const token = (await cookies()).get(ACCESS_COOKIE)?.value;
  if (!token) return new Response(null, { status: 401 });
  const result = await nexusApi(token, await requestClientIp()).GET("/me/notifications/unread-count").catch(() => null);
  const unread = parseUnread(result?.data);
  if (unread === null) {
    return new Response(null, { status: result?.response.status === 401 ? 401 : 503 });
  }
  return Response.json({ unread }, { headers: { "Cache-Control": "no-store" } });
}

import { createHash } from "node:crypto";
import { cookies } from "next/headers";
import { projectActivityStream } from "@/server/realtime";
import { ACCESS_COOKIE, REFRESH_COOKIE } from "@/server/session";
import { isUuid, StreamLimiter } from "@/server/sse";

/** Bounded: a browser keeps at most a few streams per session; the process at most this many. */
const limiter = new StreamLimiter(1_000, 5);

/**
 * GET /events/projects/{id} - Server-Sent Events of a project's activity (ADR-058). Same origin,
 * authenticated by the session cookies (SameSite=Strict); access is decided by the API when the
 * bridge subscribes. Read-only: nothing here changes state.
 */
export async function GET(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  if (!isUuid(id)) {
    return new Response(null, { status: 404 });
  }
  const jar = await cookies();
  const access = jar.get(ACCESS_COOKIE)?.value;
  const session = jar.get(REFRESH_COOKIE)?.value;
  if (!access || !session) {
    return new Response(null, { status: 401 });
  }
  const release = limiter.acquire(createHash("sha256").update(session).digest("hex"));
  if (!release) {
    return new Response(null, { status: 503, headers: { "Retry-After": "5" } });
  }
  return new Response(projectActivityStream(id, access, release, request.signal), {
    headers: {
      "Content-Type": "text/event-stream; charset=utf-8",
      "Cache-Control": "no-store, no-transform",
      "X-Accel-Buffering": "no",
      Connection: "keep-alive",
    },
  });
}

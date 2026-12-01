import { cookies } from "next/headers";
import { readCapped } from "@/lib/capped";
import { messageFor, problemCode } from "@/lib/problem";
import type { components } from "@/api/schema";
import { nexusApi } from "@/server/api";
import { refusedRequest } from "@/server/origin";
import { ACCESS_COOKIE, requestClientIp } from "@/server/session";
import { isUuid } from "@/server/sse";

const MAX_BODY = 1_000_000;   // bytes; the page sends at most 800 kB of issues

const failed = (status: number, message: string) =>
  Response.json({ error: message }, { status, headers: { "Cache-Control": "no-store" } });

/**
 * POST /projects/{id}/import/batch {source, dryRun, items} - one batch of an import (ADR-074).
 *
 * A route and not a Server Action: a file needs many calls, and each action would make the page
 * render again and hold up every other action. Sending a batch twice creates nothing new, so it
 * has no Idempotency-Key. The API checks permissions and every value.
 */
export async function POST(request: Request, { params }: { params: Promise<{ id: string }> }): Promise<Response> {
  const { id } = await params;
  const refused = refusedRequest(request);
  if (refused) return failed(refused.status, refused.message);
  if (!isUuid(id)) return failed(404, messageFor("project_not_found"));
  const token = (await cookies()).get(ACCESS_COOKIE)?.value;
  if (!token) return failed(401, messageFor("unauthenticated"));

  const text = await readCapped(request, MAX_BODY);
  if (text === null) return failed(413, "This part of the file is too large.");
  let body: Record<string, unknown> | null = null;
  try {
    body = JSON.parse(text);
  } catch {
    // refused below
  }
  // dryRun must be a real boolean: a damaged preview must never become an import.
  if (!body || typeof body.source !== "string" || typeof body.dryRun !== "boolean" || !Array.isArray(body.items)) {
    return failed(400, messageFor("validation_failed"));
  }
  const result = await nexusApi(token, await requestClientIp())
    .POST("/projects/{projectId}/issue-imports", {
      params: { path: { projectId: id } },
      body: {
        source: body.source, dryRun: body.dryRun, items: body.items as components["schemas"]["IssueToImport"][],
      },
    })
    .catch(() => null);
  if (!result) return failed(504, "Nexus took too long to answer.");
  if (!result.data) return failed(result.response.status, messageFor(problemCode(result.error)));
  const { created, alreadyImported, newLabels } = result.data;
  return Response.json(
    { created: created ?? 0, alreadyImported: alreadyImported ?? 0, newLabels: newLabels ?? [] },
    { headers: { "Cache-Control": "no-store" } },
  );
}

import { cookies } from "next/headers";
import type { components } from "@/api/schema";
import { EXPORT_FORMAT, MAX_FILE_BYTES, MAX_ITEMS, PARTIAL, type ExportPart } from "@/lib/importer";
import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { ACCESS_COOKIE, requestClientIp } from "@/server/session";
import { isUuid } from "@/server/sse";

// Bound the number of upstream calls in one browser download.
const MAX_PAGES_PER_PART = 25;

const failed = (status: number, message: string) =>
  new Response(message, { status, headers: { "Cache-Control": "no-store", "Content-Type": "text/plain; charset=utf-8" } });

/**
 * GET /projects/{id}/export - the project's issues as files that Nexus can import (ADR-074): what
 * the caller can already read, without the trash, comments or people.
 *
 * A large project is split into parts, each one a valid file. A part must NEVER pass for the whole
 * project: the file says so, the importer shows it, and so does the file's name, even when it is
 * downloaded from the address alone. If a page cannot be read, there is no file.
 */
export async function GET(request: Request, { params }: { params: Promise<{ id: string }> }): Promise<Response> {
  const { id } = await params;
  if (!isUuid(id)) return failed(404, messageFor("project_not_found"));
  const token = (await cookies()).get(ACCESS_COOKIE)?.value;
  if (!token) return failed(401, messageFor("unauthenticated"));
  const api = nexusApi(token, await requestClientIp());
  const readPage = (cursor?: string) => api.GET("/projects/{projectId}/issues", {
    params: { path: { projectId: id }, query: { sort: "createdAt", limit: 50, cursor } },
  });

  const cursorParam = new URL(request.url).searchParams.get("cursor") ?? undefined;
  const [found, first] = await Promise.all([api.GET("/projects/{id}", { params: { path: { id } } }), readPage(cursorParam)])
    .catch(() => [null, null] as const);
  if (!found || !first) return failed(504, messageFor("unavailable"));
  if (!found.data) return failed(found.response.status, messageFor(problemCode(found.error)));
  if (!first.data) return failed(first.response.status, messageFor(problemCode(first.error)));

  const { key, name } = found.data;
  const encoder = new TextEncoder();
  const exportedAt = new Date().toISOString();
  const head = (part: ExportPart | undefined) => encoder.encode(
    `${JSON.stringify({ format: EXPORT_FORMAT, version: 1, exportedAt, project: { key, name }, part }).slice(0, -1)},"issues":[`);
  const chunks: Uint8Array<ArrayBuffer>[] = [];
  const end = encoder.encode("\n]}\n");
  let bytes = head({ first: false, last: false }).byteLength + end.byteLength;   // the longest head
  let count = 0;
  let cursor = cursorParam;
  let page = first.data;

  for (let pages = 1; ; pages++) {
    const items = page.items ?? [];
    const chunk = encoder.encode(items.map((issue, i) => `${count || i ? "," : ""}\n${JSON.stringify(exported(issue))}`).join(""));
    if (bytes + chunk.byteLength > MAX_FILE_BYTES || count + items.length > MAX_ITEMS) {
      if (count === 0) return failed(413, "This page of issues is too large to export.");
      break;
    }
    chunks.push(chunk);
    bytes += chunk.byteLength;
    count += items.length;
    cursor = page.nextCursor ?? undefined;
    if (!cursor || count === MAX_ITEMS || pages === MAX_PAGES_PER_PART) break;
    const next = await readPage(cursor).catch(() => null);
    if (!next) return failed(504, messageFor("unavailable"));
    if (!next.data) return failed(next.response.status, messageFor(problemCode(next.error)));
    page = next.data;
  }
  // Known only now: whether other parts come before or after this one.
  const part = cursorParam || cursor ? { first: !cursorParam, last: !cursor } : undefined;

  return new Response(new Blob([head(part), ...chunks, end]), {
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      // Project keys are only A-Z and 0-9, but nothing else may reach a header.
      "Content-Disposition": `attachment; filename="nexus-${(key ?? "").replace(/[^A-Z0-9]/g, "")}-issues${part ? PARTIAL : ""}.json"`,
      "Cache-Control": "no-store",
      ...(cursor ? { "X-Nexus-Next-Cursor": encodeURIComponent(cursor) } : {}),
    },
  });
}

function exported(issue: components["schemas"]["IssueResponse"]) {
  return {
    id: issue.id, key: issue.key, title: issue.title, description: issue.description, status: issue.status,
    priority: issue.priority, createdAt: issue.createdAt,
    labels: (issue.labels ?? []).map((label) => ({ name: label.name, color: label.color })),
  };
}

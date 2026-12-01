import { cookies } from "next/headers";
import type { components } from "@/api/schema";
import { EXPORT_FORMAT } from "@/lib/importer";
import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { ACCESS_COOKIE, requestClientIp } from "@/server/session";
import { isUuid } from "@/server/sse";

const failed = (status: number, message: string) =>
  new Response(message, { status, headers: { "Cache-Control": "no-store", "Content-Type": "text/plain; charset=utf-8" } });

/**
 * GET /projects/{id}/export - the project's issues as a file that Nexus can import (ADR-074): what
 * the caller can already read, page by page, without the trash, comments or people.
 *
 * Streamed, so a large project is never held in memory. If a page fails midway, the download FAILS
 * and what arrived is not valid JSON: a partial file can never pass for a complete one.
 */
export async function GET(_: Request, { params }: { params: Promise<{ id: string }> }): Promise<Response> {
  const { id } = await params;
  if (!isUuid(id)) return failed(404, messageFor("project_not_found"));
  const token = (await cookies()).get(ACCESS_COOKIE)?.value;
  if (!token) return failed(401, messageFor("unauthenticated"));
  const api = nexusApi(token, await requestClientIp());
  const readPage = (cursor?: string) => api.GET("/projects/{projectId}/issues", {
    params: { path: { projectId: id }, query: { sort: "createdAt", limit: 100, cursor } },
  });

  const [found, first] = await Promise.all([api.GET("/projects/{id}", { params: { path: { id } } }), readPage()])
    .catch(() => [null, null] as const);
  if (!found || !first) return failed(504, messageFor("unavailable"));
  if (!found.data) return failed(found.response.status, messageFor(problemCode(found.error)));
  if (!first.data) return failed(first.response.status, messageFor(problemCode(first.error)));

  const { key, name } = found.data;
  const encoder = new TextEncoder();
  let page: typeof first.data | null = first.data;
  let separator = "";
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      const head = JSON.stringify({ format: EXPORT_FORMAT, version: 1, exportedAt: new Date().toISOString(), project: { key, name } });
      controller.enqueue(encoder.encode(`${head.slice(0, -1)},"issues":[`));
    },
    async pull(controller) {
      if (!page) {
        controller.enqueue(encoder.encode("\n]}\n"));
        controller.close();
        return;
      }
      let chunk = "";
      for (const issue of page.items ?? []) {
        chunk += `${separator}\n${JSON.stringify(exported(issue))}`;
        separator = ",";
      }
      const cursor = page.nextCursor;
      if (cursor) {
        const next = await readPage(cursor);
        if (!next.data) throw new Error(`Nexus API answered ${next.response.status}`);
        page = next.data;
      } else {
        page = null;
      }
      controller.enqueue(encoder.encode(chunk));
    },
  });
  return new Response(body, {
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      // Project keys are only A-Z and 0-9, but nothing else may reach a header.
      "Content-Disposition": `attachment; filename="nexus-${(key ?? "").replace(/[^A-Z0-9]/g, "")}-issues.json"`,
      "Cache-Control": "no-store",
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

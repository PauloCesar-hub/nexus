"use server";

import { redirect } from "next/navigation";
import type { Comment } from "@/lib/comments";
import { changedFields, type EditState, type IssueFields } from "@/lib/conflict";
import { sendDraft } from "@/lib/draft";
import { issueStamp } from "@/lib/issues";
import { messageFor, problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";

function fieldsOf(form: FormData, prefix: string): IssueFields {
  return {
    title: String(form.get(`${prefix}title`) ?? ""),
    description: String(form.get(`${prefix}description`) ?? ""),
    priority: String(form.get(`${prefix}priority`) ?? ""),
    status: String(form.get(`${prefix}status`) ?? ""),
  };
}

/**
 * One save of the editor. Sends ONLY the fields the user changed, conditioned on the version
 * the page was rendered with. On `version_conflict` it reloads the issue and hands both back.
 */
export async function saveIssue(_: EditState, form: FormData): Promise<EditState> {
  const api = await signedInApi();
  const id = String(form.get("id") ?? "");
  const expectedVersion = Number(form.get("expectedVersion"));
  const base = fieldsOf(form, "base_");
  const draft = changedFields(base, fieldsOf(form, ""));

  if (draft.title !== undefined || draft.description !== undefined || draft.priority !== undefined) {
    const update = await api.PATCH("/issues/{id}", {
      params: { path: { id } },
      body: { title: draft.title, description: draft.description, priority: draft.priority, expectedVersion },
    });
    if (!update.data) return failure(api, id, update.error, draft);
    if (draft.status !== undefined) {
      // The status change is a second, separate write conditioned on the version just produced.
      const status = await api.PATCH("/issues/{id}/status", {
        params: { path: { id } },
        body: { status: draft.status, expectedVersion: update.data.version! },
      });
      if (!status.data) return failure(api, id, status.error, { status: draft.status });
    }
  } else if (draft.status !== undefined) {
    const status = await api.PATCH("/issues/{id}/status", {
      params: { path: { id } },
      body: { status: draft.status, expectedVersion },
    });
    if (!status.data) return failure(api, id, status.error, draft);
  }
  redirect(`/issues/${id}`);   // re-render with the new version
}

async function failure(
  api: Awaited<ReturnType<typeof signedInApi>>,
  id: string,
  error: unknown,
  draft: Partial<IssueFields>,
): Promise<EditState> {
  const code = problemCode(error);
  if (code !== "version_conflict") {
    return { kind: "error", message: messageFor(code) };
  }
  const reloaded = await api.GET("/issues/{id}", { params: { path: { id } } });
  if (!reloaded.data) {
    return { kind: "error", message: messageFor(problemCode(reloaded.error)) };
  }
  const i = reloaded.data;
  return {
    kind: "conflict",
    current: {
      title: i.title ?? "",
      description: i.description ?? "",
      priority: i.priority ?? "",
      status: i.status ?? "",
      version: i.version ?? 0,
    },
    draft,
  };
}

/** What the issue looks like now, to compare with the page. Null = it could not be read. */
export async function readStamp(id: string): Promise<string | null> {
  const api = await signedInApi();
  const issue = await api.GET("/issues/{id}", { params: { path: { id } } });
  return issue.data ? issueStamp(issue.data) : null;
}

export type CommentPage = { items: Comment[]; nextCursor?: string };

/** One page of comments, oldest first. Null = it could not be read. */
export async function readComments(issueId: string, cursor?: string): Promise<CommentPage | null> {
  const api = await signedInApi();
  const page = await api.GET("/issues/{issueId}/comments", {
    params: { path: { issueId }, query: { limit: 100, cursor } },
  });
  return page.data ? { items: (page.data.items ?? []) as Comment[], nextCursor: page.data.nextCursor } : null;
}

export type CommentState = { error: string | null; added?: { id: string; body: string } };

/**
 * Adds a comment and returns it for the list. It must NOT refresh the page: that would reset an
 * issue editor with unsaved changes (ADR-058).
 */
export async function addComment(_: CommentState, form: FormData): Promise<CommentState> {
  const api = await signedInApi();
  const issueId = String(form.get("issueId") ?? "");
  const body = String(form.get("body") ?? "");   // stored verbatim (ADR-016)
  if (!body.trim()) return { error: "Write something first." };
  const result = await sendDraft(form, (headers) =>
    api.POST("/issues/{issueId}/comments", { headers, params: { path: { issueId } }, body: { body } }));
  if ("error" in result) return result;
  return { error: null, added: { id: result.data.id, body } };
}

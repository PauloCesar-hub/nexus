"use server";

import { redirect } from "next/navigation";
import type { Comment } from "@/lib/comments";
import { change, type Outcome } from "@/lib/change";
import { changedFields, type EditState, type IssueFields } from "@/lib/conflict";
import { sendDraft } from "@/lib/draft";
import { messageFor, problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";

type Api = Awaited<ReturnType<typeof signedInApi>>;

function fieldsOf(form: FormData, prefix: string): IssueFields {
  return {
    title: String(form.get(`${prefix}title`) ?? ""),
    description: String(form.get(`${prefix}description`) ?? ""),
    priority: String(form.get(`${prefix}priority`) ?? ""),
    status: String(form.get(`${prefix}status`) ?? ""),
    assigneeId: String(form.get(`${prefix}assigneeId`) ?? ""),
  };
}

/**
 * One save of the editor. Sends ONLY the fields the user changed, conditioned on the version
 * the page was rendered with. The API has three separate writes, so each one is conditioned on
 * the version the previous one produced. If one is refused, only what is NOT saved yet goes back
 * to the form. On `version_conflict` it reloads the issue and hands both back.
 */
export async function saveIssue(_: EditState, form: FormData): Promise<EditState> {
  const api = await signedInApi();
  const id = String(form.get("id") ?? "");
  const path = { id };
  const left = changedFields(fieldsOf(form, "base_"), fieldsOf(form, ""));
  let expectedVersion = Number(form.get("expectedVersion"));
  let saved = false;

  if (left.title !== undefined || left.description !== undefined || left.priority !== undefined) {
    const update = await api.PATCH("/issues/{id}", {
      params: { path },
      body: { title: left.title, description: left.description, priority: left.priority, expectedVersion },
    });
    if (!update.data) return failure(api, id, update.error, left, saved);
    expectedVersion = update.data.version!;
    saved = true;
    delete left.title;
    delete left.description;
    delete left.priority;
  }
  if (left.assigneeId !== undefined) {
    const assigned = await api.PUT("/issues/{id}/assignee", {
      params: { path },
      body: { assigneeId: left.assigneeId || undefined, expectedVersion },   // none = no one
    });
    if (!assigned.data) return failure(api, id, assigned.error, left, saved);
    expectedVersion = assigned.data.version!;
    saved = true;
    delete left.assigneeId;
  }
  if (left.status !== undefined) {
    const status = await api.PATCH("/issues/{id}/status", {
      params: { path },
      body: { status: left.status, expectedVersion },
    });
    if (!status.data) return failure(api, id, status.error, left, saved);
  }
  redirect(`/issues/${id}`);   // re-render with the new version
}

async function failure(
  api: Api, id: string, error: unknown, draft: Partial<IssueFields>, saved: boolean,
): Promise<EditState> {
  const code = problemCode(error);
  if (code !== "version_conflict" && !saved) {
    return { kind: "error", message: messageFor(code) };
  }
  const reloaded = await api.GET("/issues/{id}", { params: { path: { id } } });
  if (!reloaded.data) {
    return { kind: "error", message: messageFor(problemCode(reloaded.error)) };
  }
  const i = reloaded.data;
  const current = {
    title: i.title ?? "",
    description: i.description ?? "",
    priority: i.priority ?? "",
    status: i.status ?? "",
    assigneeId: i.assigneeId ?? "",
    version: i.version ?? 0,
  };
  return code === "version_conflict"
    ? { kind: "conflict", current, draft }
    : { kind: "partial", message: messageFor(code), current, draft };
}

/** The issue's version now, to compare with the page. Null = it could not be read. */
export async function readVersion(id: string): Promise<number | null> {
  const api = await signedInApi();
  const issue = await api.GET("/issues/{id}", { params: { path: { id } } });
  return issue.data?.version ?? null;
}

/** The ids of the issue's labels. Null = they could not be read. */
export async function readLabels(id: string): Promise<string[] | null> {
  const api = await signedInApi();
  const issue = await api.GET("/issues/{id}", { params: { path: { id } } });
  return issue.data ? (issue.data.labels ?? []).map((label) => label.id ?? "") : null;
}

/**
 * Puts a label on the issue or takes it off. Both are idempotent (ADR-016), so a retry is safe.
 * Like comments, it must NOT refresh the page. Returns an error message, or null.
 */
export async function setLabel(issueId: string, labelId: string, on: boolean): Promise<string | null> {
  const api = await signedInApi();
  const options = { params: { path: { issueId, labelId } } };
  const result = on
    ? await api.POST("/issues/{issueId}/labels/{labelId}", options)
    : await api.DELETE("/issues/{issueId}/labels/{labelId}", options);
  return result.response.ok ? null : messageFor(problemCode(result.error));
}

export type CommentPage = { items: Comment[]; nextCursor?: string };

async function commentPage(api: Api, issueId: string, cursor?: string): Promise<CommentPage | null> {
  const page = await api.GET("/issues/{issueId}/comments", {
    params: { path: { issueId }, query: { limit: 100, cursor } },
  });
  return page.data ? { items: (page.data.items ?? []) as Comment[], nextCursor: page.data.nextCursor } : null;
}

/** One page of comments, oldest first. Null = it could not be read. */
export async function readComments(issueId: string, cursor?: string): Promise<CommentPage | null> {
  return commentPage(await signedInApi(), issueId, cursor);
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

export type CommentEdit =
  | { kind: "saved"; version: number }
  | { kind: "conflict"; current: Comment }
  | { kind: "error"; message: string };

const MAX_PAGES = 10;

/**
 * Edits the caller's own comment, conditioned on the version the edit STARTED from. On a conflict
 * the current comment goes back with it, never overwritten unseen. If its text is already what
 * was sent, an earlier attempt worked and only its answer was lost.
 */
export async function editComment(
  issueId: string, commentId: string, body: string, expectedVersion: number,
): Promise<CommentEdit> {
  if (!body.trim()) return { kind: "error", message: "Write something first." };
  const api = await signedInApi();
  const edited = await api.PATCH("/issues/{issueId}/comments/{commentId}", {
    params: { path: { issueId, commentId } },
    body: { body, expectedVersion },
  });
  if (edited.data) return { kind: "saved", version: edited.data.version };
  const code = problemCode(edited.error);
  if (code !== "version_conflict") return { kind: "error", message: messageFor(code) };
  let cursor: string | undefined;
  for (let read = 0; read < MAX_PAGES; read++) {
    const page = await commentPage(api, issueId, cursor);
    const current = page?.items.find((comment) => comment.id === commentId);
    if (current) {
      return current.body === body
        ? { kind: "saved", version: current.version ?? 0 }
        : { kind: "conflict", current };
    }
    cursor = page?.nextCursor;
    if (!cursor) break;
  }
  return { kind: "error", message: "This comment changed in the meantime. Copy your text and reload the page." };
}

/** Deletes a comment. One that is already gone counts as deleted. Returns an error message, or null. */
export async function deleteComment(issueId: string, commentId: string): Promise<string | null> {
  const api = await signedInApi();
  const result = await api.DELETE("/issues/{issueId}/comments/{commentId}", {
    params: { path: { issueId, commentId } },
  });
  const code = problemCode(result.error);
  return result.response.ok || code === "comment_not_found" ? null : messageFor(code);
}

/** Conditioned on the version on screen (ADR-002): never trashes an issue that just changed. */
export async function trashIssue(id: string, projectId: string, expectedVersion: number): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.DELETE("/issues/{id}", {
    params: { path: { id }, query: { expectedVersion } },
  }));
  if (outcome !== null) return outcome;
  redirect(`/projects/${projectId}`);
}

"use server";

import { redirect } from "next/navigation";
import { changedFields, type EditState, type IssueFields } from "@/lib/conflict";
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

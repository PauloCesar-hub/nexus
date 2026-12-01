"use server";

import { refresh } from "next/cache";
import { change, type Outcome } from "@/lib/change";
import { sendDraft, type DraftState } from "@/lib/draft";
import { signedInApi } from "@/server/session";

/** The API checks every permission here: these actions only pass the request on (ADR-013/014/017). */
function refreshed(outcome: Outcome): Outcome {
  if (outcome === null) refresh();
  return outcome;
}

export async function changeVisibility(id: string, form: FormData): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.PATCH("/projects/{projectId}/visibility", {
    params: { path: { projectId: id } }, body: { visibility: String(form.get("visibility") ?? "") },
  })));
}

/** An empty address removes the link. The API checks the format (RepositoryUrl, ADR-074). */
export async function changeRepository(id: string, form: FormData): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.PUT("/projects/{projectId}/repository", {
    params: { path: { projectId: id } }, body: { url: String(form.get("url") ?? "") },
  })));
}

export async function setArchived(id: string, archived: boolean): Promise<Outcome> {
  const api = await signedInApi();
  const options = { params: { path: { projectId: id } } };
  return refreshed(await change(archived
    ? api.POST("/projects/{projectId}/archive", options)
    : api.POST("/projects/{projectId}/restore", options)));
}

export async function addProjectMember(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const projectId = String(form.get("projectId") ?? "");
  const result = await sendDraft(form, async (headers) => {
    const answer = await api.POST("/projects/{projectId}/members", {
      headers, params: { path: { projectId } }, body: { email: String(form.get("email") ?? "").trim() },
    });
    // 201 without a body: sendDraft needs data to tell success from a refusal.
    return { response: answer.response, error: answer.error, data: answer.response.ok ? true : undefined };
  });
  if ("error" in result) return result;
  refresh();
  return { error: null, done: "Member added." };
}

export async function removeProjectMember(projectId: string, userId: string): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.DELETE("/projects/{projectId}/members/{userId}", {
    params: { path: { projectId, userId } },
  })));
}

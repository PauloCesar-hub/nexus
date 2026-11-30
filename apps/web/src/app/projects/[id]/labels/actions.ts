"use server";

import { refresh } from "next/cache";
import { change, type Outcome } from "@/lib/change";
import { sendDraft, type DraftState } from "@/lib/draft";
import { signedInApi } from "@/server/session";

/** Only project managers may create labels: the API decides (ADR-016). */
export async function createLabel(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const projectId = String(form.get("projectId") ?? "");
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects/{projectId}/labels", {
      headers,
      params: { path: { projectId } },
      body: { name: String(form.get("name") ?? "").trim(), color: String(form.get("color") ?? "").toUpperCase() },
    }));
  if ("error" in result) return result;
  refresh();   // the list on this page
  return { error: null, done: "Label created." };
}

export async function updateLabel(projectId: string, labelId: string, form: FormData): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.PATCH("/projects/{projectId}/labels/{labelId}", {
    params: { path: { projectId, labelId } },
    body: { name: String(form.get("name") ?? "").trim(), color: String(form.get("color") ?? "").toUpperCase() },
  }));
  if (outcome === null) refresh();
  return outcome;
}

/** Also takes it off every issue. */
export async function deleteLabel(projectId: string, labelId: string): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.DELETE("/projects/{projectId}/labels/{labelId}", {
    params: { path: { projectId, labelId } },
  }));
  if (outcome === null) refresh();
  return outcome;
}

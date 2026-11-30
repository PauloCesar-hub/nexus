"use server";

import { refresh } from "next/cache";
import { redirect } from "next/navigation";
import { change, type Outcome } from "@/lib/change";
import { sendDraft, type DraftState } from "@/lib/draft";
import { signedInApi } from "@/server/session";

const text = (form: FormData, name: string) => String(form.get(name) ?? "").trim();

export async function openIncident(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const projectId = text(form, "projectId");
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects/{projectId}/incidents", {
      headers, params: { path: { projectId } },
      body: {
        title: text(form, "title"), severity: text(form, "severity"),
        environmentId: text(form, "environmentId") || undefined,
      },
    }));
  if ("error" in result) return result;
  redirect(`/projects/${projectId}/incidents/${result.data.id}`);
}

/** Conditioned on the version on screen (ADR-002). The API owns the workflow (ADR-040). */
export async function changeIncidentStatus(
  projectId: string, incidentId: string, status: string, expectedVersion: number,
): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.POST("/projects/{projectId}/incidents/{incidentId}/status", {
    params: { path: { projectId, incidentId } }, body: { status, expectedVersion },
  }));
  if (outcome === null) refresh();
  return outcome;
}

export async function addIncidentNote(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const path = { projectId: text(form, "projectId"), incidentId: text(form, "incidentId") };
  const note = String(form.get("text") ?? "");   // stored verbatim (ADR-016)
  if (!note.trim()) return { error: "Write something first." };
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects/{projectId}/incidents/{incidentId}/notes", {
      headers, params: { path }, body: { text: note },
    }));
  if ("error" in result) return result;
  refresh();
  return { error: null, done: "Note added." };
}

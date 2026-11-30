"use server";

import { refresh } from "next/cache";
import { redirect } from "next/navigation";
import { change, type Outcome } from "@/lib/change";
import { sendDraft, type DraftState } from "@/lib/draft";
import { signedInApi } from "@/server/session";

const text = (form: FormData, name: string) => String(form.get(name) ?? "").trim();

function refreshed(outcome: Outcome): Outcome {
  if (outcome === null) refresh();
  return outcome;
}

export async function createEnvironment(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects/{projectId}/environments", {
      headers, params: { path: { projectId: text(form, "projectId") } },
      body: { name: text(form, "name"), tier: text(form, "tier") },
    }));
  if ("error" in result) return result;
  refresh();
  return { error: null, done: "Environment created." };
}

/** Conditioned on the version on screen (ADR-002). */
export async function updateEnvironment(
  projectId: string, environmentId: string, expectedVersion: number, form: FormData,
): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.PATCH("/projects/{projectId}/environments/{environmentId}", {
    params: { path: { projectId, environmentId } },
    body: { name: text(form, "name"), tier: text(form, "tier"), expectedVersion },
  })));
}

export async function setEnvironmentArchived(
  projectId: string, environmentId: string, archived: boolean,
): Promise<Outcome> {
  const api = await signedInApi();
  const options = { params: { path: { projectId, environmentId } } };
  return refreshed(await change(archived
    ? api.POST("/projects/{projectId}/environments/{environmentId}/archive", options)
    : api.POST("/projects/{projectId}/environments/{environmentId}/restore", options)));
}

/** Opens the new deployment. Coming back gives the form a new key, so the same release can go again. */
export async function requestDeployment(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const [projectId, environmentId] = [text(form, "projectId"), text(form, "environmentId")];
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects/{projectId}/environments/{environmentId}/deployments", {
      headers, params: { path: { projectId, environmentId } }, body: { release: text(form, "release") },
    }));
  if ("error" in result) return result;
  redirect(`/projects/${projectId}/deployments/${result.data.id}`);
}

export async function cancelDeployment(projectId: string, deploymentId: string): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.POST("/projects/{projectId}/deployments/{deploymentId}/cancel", {
    params: { path: { projectId, deploymentId } },
  })));
}

"use server";

import { refresh } from "next/cache";
import { change, type Outcome } from "@/lib/change";
import { sendDraft, type DraftState } from "@/lib/draft";
import { numberFrom } from "@/lib/operations";
import { signedInApi } from "@/server/session";

const text = (form: FormData, name: string) => String(form.get(name) ?? "").trim();

function refreshed(outcome: Outcome): Outcome {
  if (outcome === null) refresh();
  return outcome;
}

export async function createAlertRule(_: DraftState, form: FormData): Promise<DraftState> {
  const threshold = numberFrom(form.get("threshold"));
  if (threshold === null) return { error: "The threshold must be a number." };
  const api = await signedInApi();
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects/{projectId}/alert-rules", {
      headers, params: { path: { projectId: text(form, "projectId") } },
      body: {
        metric: text(form, "metric"), comparator: text(form, "comparator"), threshold,
        severity: text(form, "severity"), environmentId: text(form, "environmentId") || undefined,
      },
    }));
  if ("error" in result) return result;
  refresh();
  return { error: null, done: "Alert rule created." };
}

/** A disabled rule cannot be enabled again: the API has no such operation. */
export async function disableAlertRule(projectId: string, ruleId: string): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.POST("/projects/{projectId}/alert-rules/{ruleId}/disable", {
    params: { path: { projectId, ruleId } },
  })));
}

/**
 * Each trigger has ONE action and its own fields, and the API refuses the other trigger's
 * (ADR-042). So each trigger has its own form, and only its own fields are sent.
 */
export async function createAutomation(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const name = text(form, "name");
  const trigger = text(form, "trigger");
  const body = trigger === "DEPLOYMENT_FINISHED" ? {
    name, trigger, severity: text(form, "severity"),
    statuses: text(form, "statuses").split(",").filter(Boolean),
    environmentId: text(form, "environmentId") || undefined,
  } : {
    name, trigger, minSeverity: text(form, "minSeverity") || undefined, note: text(form, "note"),
  };
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects/{projectId}/automations", {
      headers, params: { path: { projectId: text(form, "projectId") } }, body,
    }));
  if ("error" in result) return result;
  refresh();
  return { error: null, done: "Automation created." };
}

export async function setAutomationEnabled(projectId: string, automationId: string, enabled: boolean): Promise<Outcome> {
  const api = await signedInApi();
  const options = { params: { path: { projectId, automationId } } };
  return refreshed(await change(enabled
    ? api.POST("/projects/{projectId}/automations/{automationId}/enable", options)
    : api.POST("/projects/{projectId}/automations/{automationId}/disable", options)));
}

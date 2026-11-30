"use server";

import { refresh } from "next/cache";
import { redirect } from "next/navigation";
import { change, type Outcome } from "@/lib/change";
import { sendDraft, type DraftState } from "@/lib/draft";
import { signedInApi } from "@/server/session";

export async function addMember(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const organizationId = String(form.get("organizationId") ?? "");
  const email = String(form.get("email") ?? "").trim();
  const result = await sendDraft(form, (headers) =>
    api.POST("/organizations/{organizationId}/members", {
      headers,
      params: { path: { organizationId } },
      body: { email, role: String(form.get("role") ?? "") },
    }));
  if ("error" in result) return result;
  refresh();   // the list on this page
  return { error: null, done: "Member added." };
}

export async function changeRole(organizationId: string, userId: string, form: FormData): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.PATCH("/organizations/{organizationId}/members/{userId}", {
    params: { path: { organizationId, userId } }, body: { role: String(form.get("role") ?? "") },
  }));
  if (outcome === null) refresh();
  return outcome;
}

/** Removing yourself is leaving: you can no longer see this page, so it goes to the dashboard. */
export async function removeMember(organizationId: string, userId: string, leaving: boolean): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.DELETE("/organizations/{organizationId}/members/{userId}", {
    params: { path: { organizationId, userId } },
  }));
  if (outcome !== null) return outcome;
  if (leaving) redirect("/dashboard");
  refresh();
  return null;
}

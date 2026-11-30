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

export async function createTeam(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const organizationId = text(form, "organizationId");
  const result = await sendDraft(form, (headers) =>
    api.POST("/organizations/{organizationId}/teams", {
      headers, params: { path: { organizationId } },
      body: { name: text(form, "name"), slug: text(form, "slug"), description: text(form, "description") || undefined },
    }));
  if ("error" in result) return result;
  redirect(`/organizations/${organizationId}/teams/${result.data.id}`);
}

/** Conditioned on the version on screen (ADR-002). An empty description clears it. */
export async function updateTeam(
  organizationId: string, teamId: string, expectedVersion: number, form: FormData,
): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.PATCH("/organizations/{organizationId}/teams/{teamId}", {
    params: { path: { organizationId, teamId } },
    body: { name: text(form, "name"), description: text(form, "description"), expectedVersion },
  })));
}

export async function setTeamArchived(organizationId: string, teamId: string, archived: boolean): Promise<Outcome> {
  const api = await signedInApi();
  const options = { params: { path: { organizationId, teamId } } };
  return refreshed(await change(archived
    ? api.POST("/organizations/{organizationId}/teams/{teamId}/archive", options)
    : api.POST("/organizations/{organizationId}/teams/{teamId}/restore", options)));
}

/** Adding and removing are idempotent in the API (a set), so a retry needs no key. */
export async function addTeamMember(organizationId: string, teamId: string, form: FormData): Promise<Outcome> {
  const userId = text(form, "userId");
  if (!userId) return "Choose a person.";
  const api = await signedInApi();
  return refreshed(await change(api.PUT("/organizations/{organizationId}/teams/{teamId}/members/{userId}", {
    params: { path: { organizationId, teamId, userId } },
  })));
}

export async function removeTeamMember(organizationId: string, teamId: string, userId: string): Promise<Outcome> {
  const api = await signedInApi();
  return refreshed(await change(api.DELETE("/organizations/{organizationId}/teams/{teamId}/members/{userId}", {
    params: { path: { organizationId, teamId, userId } },
  })));
}

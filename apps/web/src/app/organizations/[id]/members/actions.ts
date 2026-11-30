"use server";

import { refresh } from "next/cache";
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

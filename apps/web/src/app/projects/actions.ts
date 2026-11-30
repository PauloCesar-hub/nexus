"use server";

import { redirect } from "next/navigation";
import { sendDraft, type DraftState } from "@/lib/draft";
import { signedInApi } from "@/server/session";

const text = (form: FormData, name: string) => String(form.get(name) ?? "").trim();

export async function createOrganization(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const result = await sendDraft(form, (headers) =>
    api.POST("/organizations", { headers, body: { name: text(form, "name"), slug: text(form, "slug") } }));
  if ("error" in result) return result;
  redirect(`/projects?${new URLSearchParams({ org: result.data.id ?? "" })}`);
}

export async function createProject(_: DraftState, form: FormData): Promise<DraftState> {
  const api = await signedInApi();
  const result = await sendDraft(form, (headers) =>
    api.POST("/projects", {
      headers,
      body: {
        organizationId: text(form, "organizationId"),
        name: text(form, "name"),
        key: text(form, "key"),
        description: text(form, "description") || undefined,
        visibility: text(form, "visibility"),
      },
    }));
  if ("error" in result) return result;
  redirect(`/projects/${result.data.id}`);
}

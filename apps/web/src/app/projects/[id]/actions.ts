"use server";

import { redirect } from "next/navigation";
import { messageFor, problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";

export type CreateState = { error: string | null };

export async function createIssue(_: CreateState, form: FormData): Promise<CreateState> {
  const api = await signedInApi();
  const projectId = String(form.get("projectId") ?? "");
  const title = String(form.get("title") ?? "").trim();
  const description = String(form.get("description") ?? "").trim();
  const response = await api.POST("/issues", {
    body: { projectId, title, description: description || undefined, priority: "MEDIUM" },
  });
  if (!response.data) {
    return { error: messageFor(problemCode(response.error)) };
  }
  redirect(`/issues/${response.data.id}`);
}

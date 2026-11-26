"use server";

import { redirect } from "next/navigation";
import { messageFor, problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";

export type CreateState = { error: string | null };

export async function createIssue(_: CreateState, form: FormData): Promise<CreateState> {
  const api = await signedInApi();
  const requestKey = form.get("requestKey");
  if (typeof requestKey !== "string" || !requestKey) {
    return { error: "Refresh the page and try again." };
  }
  const projectId = String(form.get("projectId") ?? "");
  const title = String(form.get("title") ?? "").trim();
  const description = String(form.get("description") ?? "").trim();
  const retry = { error: "The save could not be confirmed. Try again with the same details." };
  let response;
  try {
    response = await api.POST("/issues", {
      headers: { "Idempotency-Key": requestKey },
      body: { projectId, title, description: description || undefined, priority: "MEDIUM" },
    });
  } catch {
    return retry;
  }
  if (response.response.status >= 500 || problemCode(response.error) === "idempotency_request_in_progress") {
    return retry;
  }
  if (!response.data) {
    return { error: messageFor(problemCode(response.error)) };
  }
  redirect(`/issues/${response.data.id}`);
}

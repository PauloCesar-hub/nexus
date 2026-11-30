"use server";

import { refresh } from "next/cache";
import { redirect } from "next/navigation";
import { messageFor, problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { isUuid } from "@/server/sse";

/** Marks one as read, or all of them without an id. Idempotent. Returns an error message, or null. */
export async function markRead(id?: string): Promise<string | null> {
  const api = await signedInApi();
  const result = id === undefined
    ? await api.POST("/me/notifications/read-all")
    : await api.POST("/me/notifications/{id}/read", { params: { path: { id } } });
  if (!result.response.ok) return messageFor(problemCode(result.error));
  refresh();   // the list on this page
  return null;
}

/** Opens the issue and marks its notification as read. Opening matters more: it never fails on the mark. */
export async function openNotification(form: FormData): Promise<void> {
  const [id, issueId] = [form.get("id"), form.get("issueId")];
  const api = await signedInApi();
  if (!isUuid(id) || !isUuid(issueId)) redirect("/notifications");
  await api.POST("/me/notifications/{id}/read", { params: { path: { id } } }).catch(() => undefined);
  redirect(`/issues/${issueId}`);
}

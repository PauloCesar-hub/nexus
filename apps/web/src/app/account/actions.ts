"use server";

import { redirect } from "next/navigation";
import { change, type Outcome } from "@/lib/change";
import { messageFor, problemCode } from "@/lib/problem";
import { clearTokens, signedInApi } from "@/server/session";

export type ResendState = { error: string | null; sent: boolean };

export async function resendVerification(): Promise<ResendState> {
  const api = await signedInApi();
  let response;
  try {
    response = await api.POST("/me/verify-email/resend");
  } catch {
    return { error: messageFor("unavailable"), sent: false };
  }
  if (!response.response.ok) {
    return { error: messageFor(problemCode(response.error)), sent: false };
  }
  return { error: null, sent: true };
}

/** The API revokes every session, this one included (ADR-020): so this browser signs in again. */
export async function changePassword(form: FormData): Promise<Outcome> {
  const newPassword = String(form.get("newPassword") ?? "");   // verbatim (ADR-007)
  if (newPassword !== String(form.get("confirmation") ?? "")) return "The two new passwords are different.";
  const api = await signedInApi();
  const outcome = await change(api.POST("/me/password", {
    body: { currentPassword: String(form.get("currentPassword") ?? ""), newPassword },
  }));
  if (outcome !== null) return outcome;
  await clearTokens();
  redirect("/login?notice=password-reset");
}

export async function deactivateAccount(form: FormData): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.POST("/me/deactivate", {
    body: { currentPassword: String(form.get("currentPassword") ?? "") },
  }));
  if (outcome !== null) return outcome;
  await clearTokens();
  redirect("/login?notice=deactivated");
}

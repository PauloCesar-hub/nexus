"use server";

import { redirect } from "next/navigation";
import { isAccountToken } from "@/lib/accountToken";
import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { clearTokens, requestClientIp } from "@/server/session";

export type ResetState = { error: string | null };

export async function resetPassword(_: ResetState, form: FormData): Promise<ResetState> {
  const token = form.get("token");
  const newPassword = String(form.get("password") ?? "");   // verbatim (ADR-007)
  if (!isAccountToken(token)) {
    return { error: messageFor("invalid_token") };
  }
  if (newPassword !== String(form.get("confirmation") ?? "")) {
    return { error: "The two passwords are different." };
  }
  let response;
  try {
    response = await nexusApi(null, await requestClientIp())
      .POST("/auth/password/reset", { body: { token, newPassword } });
  } catch {
    return { error: messageFor("unavailable") };
  }
  if (!response.response.ok) {
    return { error: messageFor(problemCode(response.error)) };
  }
  // The API revoked every refresh token of the account (ADR-020): drop this browser's session too.
  await clearTokens();
  redirect("/login?notice=password-reset");
}

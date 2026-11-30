"use server";

import { messageFor, problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";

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

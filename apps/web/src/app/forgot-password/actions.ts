"use server";

import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { requestClientIp } from "@/server/session";

export type ForgotState = { error: string | null; sent: boolean };

/** The API answers 202 whatever the address (ADR-019), and so does this: no account enumeration. */
export async function requestReset(_: ForgotState, form: FormData): Promise<ForgotState> {
  let response;
  try {
    response = await nexusApi(null, await requestClientIp())
      .POST("/auth/password/forgot", { body: { email: String(form.get("email") ?? "").trim() } });
  } catch {
    return { error: messageFor("unavailable"), sent: false };
  }
  if (!response.response.ok) {
    return { error: messageFor(problemCode(response.error)), sent: false };
  }
  return { error: null, sent: true };
}

"use server";

import { isAccountToken } from "@/lib/accountToken";
import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { requestClientIp } from "@/server/session";

export type VerifyState = { error: string | null; verified: boolean };

export async function verifyEmail(_: VerifyState, form: FormData): Promise<VerifyState> {
  const token = form.get("token");
  if (!isAccountToken(token)) {
    return { error: messageFor("invalid_token"), verified: false };
  }
  let response;
  try {
    response = await nexusApi(null, await requestClientIp()).POST("/auth/verify-email", { body: { token } });
  } catch {
    return { error: messageFor("unavailable"), verified: false };
  }
  if (!response.response.ok) {
    return { error: messageFor(problemCode(response.error)), verified: false };
  }
  return { error: null, verified: true };
}

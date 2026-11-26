"use server";

import { redirect } from "next/navigation";
import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { requestClientIp, storeTokens } from "@/server/session";
import { safeNext } from "@/server/tokens";

/** The e-mail comes back so the form can keep it: React resets a form after its action runs. */
export type LoginState = { error: string | null; email: string };

export async function login(_: LoginState, form: FormData): Promise<LoginState> {
  const email = String(form.get("email") ?? "");
  const password = String(form.get("password") ?? "");
  const next = safeNext(String(form.get("next") ?? ""));
  let response;
  try {
    response = await nexusApi(null, await requestClientIp()).POST("/auth/login", { body: { email, password } });
  } catch {
    return { error: messageFor("unavailable"), email };
  }
  if (!response.data) {
    return { error: messageFor(problemCode(response.error)), email };
  }
  const { accessToken, refreshToken, expiresInSeconds, refreshExpiresInSeconds } = response.data;
  if (!accessToken || !refreshToken || !expiresInSeconds || !refreshExpiresInSeconds) {
    return { error: messageFor("unknown"), email };
  }
  await storeTokens({ accessToken, refreshToken, expiresInSeconds, refreshExpiresInSeconds });
  redirect(next);
}

"use server";

import { redirect } from "next/navigation";
import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { requestClientIp } from "@/server/session";

/** Never carries the password back: only what the form may show again. */
export type RegisterState = { error: string | null; email: string; displayName: string };

export async function register(_: RegisterState, form: FormData): Promise<RegisterState> {
  const email = String(form.get("email") ?? "").trim();
  const displayName = String(form.get("displayName") ?? "").trim();
  const password = String(form.get("password") ?? "");   // verbatim: the API owns the policy (ADR-007)
  const failed = (code: string) => ({ error: messageFor(code), email, displayName });
  if (password !== String(form.get("confirmation") ?? "")) {
    return { error: "The two passwords are different.", email, displayName };
  }
  let response;
  try {
    response = await nexusApi(null, await requestClientIp())
      .POST("/auth/register", { body: { email, displayName, password } });
  } catch {
    return failed("unavailable");
  }
  if (!response.response.ok) {
    return failed(problemCode(response.error));
  }
  redirect("/login?notice=registered");
}

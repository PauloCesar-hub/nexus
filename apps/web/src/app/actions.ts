"use server";

import { cookies } from "next/headers";
import { redirect } from "next/navigation";
import { nexusApi } from "@/server/api";
import { clearTokens, REFRESH_COOKIE, requestClientIp } from "@/server/session";

/** Revokes the refresh token at the API (best effort), then forgets the session here. */
export async function logout(): Promise<void> {
  const refreshToken = (await cookies()).get(REFRESH_COOKIE)?.value;
  if (refreshToken) {
    try {
      await nexusApi(null, await requestClientIp()).POST("/auth/logout", { body: { refreshToken } });
    } catch {
      // API unreachable: the cookies are still cleared; the token expires on its own.
    }
  }
  await clearTokens();
  redirect("/login");
}

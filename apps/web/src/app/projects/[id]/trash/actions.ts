"use server";

import { refresh } from "next/cache";
import { change, type Outcome } from "@/lib/change";
import { signedInApi } from "@/server/session";

/** Conditioned on the version shown (ADR-002). */
export async function restoreIssue(id: string, expectedVersion: number): Promise<Outcome> {
  const api = await signedInApi();
  const outcome = await change(api.POST("/issues/{id}/restore", {
    params: { path: { id } }, body: { expectedVersion },
  }));
  if (outcome === null) refresh();
  return outcome;
}

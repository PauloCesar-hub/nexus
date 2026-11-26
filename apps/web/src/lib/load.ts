import "server-only";
import { notFound, redirect } from "next/navigation";

/**
 * What a page does with an API answer: data, or the matching page state. 401 = the session is
 * gone (to login); 404 = not found (also what the API says for another tenant's resource).
 */
export function orPage<T>(result: { data?: T; error?: unknown; response: Response }): T {
  if (result.data !== undefined) return result.data;
  if (result.response.status === 401) redirect("/login");
  if (result.response.status === 404) notFound();
  throw new Error(`Nexus API answered ${result.response.status}`);
}

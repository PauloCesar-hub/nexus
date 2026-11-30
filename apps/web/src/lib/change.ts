import { messageFor, problemCode } from "./problem";

/** The outcome of a change: an error message, or null when it worked. */
export type Outcome = string | null;

/**
 * Runs one API change. It sends NO Idempotency-Key on purpose, unlike sendDraft: a repeated change
 * must act on the CURRENT state. With a key, the API would replay the old answer, and the page would
 * show success although someone else has changed it since.
 */
export async function change(request: Promise<{ response: Response; error?: unknown }>): Promise<Outcome> {
  const result = await request.catch(() => null);
  if (!result) return messageFor("unavailable");
  return result.response.ok ? null : messageFor(problemCode(result.error));
}

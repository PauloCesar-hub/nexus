import { messageFor, problemCode } from "./problem";

export type DraftState = { error: string | null; done?: string };

type Answer<T> = { data?: T; error?: unknown; response: { status: number } };

/**
 * Sends a create request once per draft (ADR-028): the form's key changes only when its content
 * does, so retrying after a lost answer cannot create a second one. Without a key, nothing is sent.
 */
export async function sendDraft<T>(
  form: FormData,
  send: (headers: { "Idempotency-Key": string }) => Promise<Answer<T>>,
): Promise<{ data: T } | { error: string }> {
  const key = form.get("requestKey");
  if (typeof key !== "string" || !key) {
    return { error: "Refresh the page and try again." };
  }
  const retry = { error: "The save could not be confirmed. Try again with the same details." };
  let answer: Answer<T>;
  try {
    answer = await send({ "Idempotency-Key": key });
  } catch {
    return retry;
  }
  if (answer.response.status >= 500 || problemCode(answer.error) === "idempotency_request_in_progress") {
    return retry;
  }
  return answer.data === undefined ? { error: messageFor(problemCode(answer.error)) } : { data: answer.data };
}

/**
 * API error bodies (ADR-010): clients key on the stable `error` CODE, never on the English
 * `message`. Messages shown here are the client's own, chosen per code.
 */
export type Problem = {
  status?: number;
  error?: string;
  message?: string;
  fieldErrors?: { field: string; code: string; message: string }[];
};

const MESSAGES: Record<string, string> = {
  invalid_credentials: "E-mail or password is wrong.",
  rate_limited: "Too many attempts. Wait a moment and try again.",
  too_many_attempts: "Too many attempts for this account. Wait a moment and try again.",
  validation_failed: "Some fields are not valid.",
  version_conflict: "Someone else changed this issue while you were editing it.",
  invalid_transition: "That status change is not allowed from the current status.",
  project_archived: "This project is archived: it is read-only.",
  email_already_in_use: "An account with this e-mail already exists.",
  email_already_verified: "This e-mail is already confirmed.",
  invalid_password: "This password is not allowed. Check the rules next to the field.",
  invalid_token: "This link is invalid or has expired. Ask for a new one.",
  slug_already_in_use: "Another organization already uses this short name.",
  project_key_already_in_use: "Another project in this organization already uses this key.",
  already_member: "This person is already a member.",
  user_not_found: "No account uses this e-mail. The person must create one first.",
  invalid_request: "Some fields are not valid. Check the format next to each field.",
  invalid_assignee: "This person cannot see the project, so the issue cannot be assigned to them.",
  notification_not_found: "This notification is no longer available.",
  comment_not_found: "This comment was deleted.",
  label_not_found: "This label was deleted.",
  label_name_taken: "This project already has a label with that name.",
  forbidden: "You do not have permission to do that.",
};

export function problemCode(body: unknown): string {
  if (body && typeof body === "object" && "error" in body && typeof (body as Problem).error === "string") {
    return (body as Problem).error as string;
  }
  return "unknown";
}

export function messageFor(code: string): string {
  return MESSAGES[code] ?? "Something went wrong. Try again.";
}

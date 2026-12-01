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
  version_conflict: "Someone else changed this in the meantime. Reload the page to see it.",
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
  label_limit_reached: "The project would have more than 200 labels. Remove some labels from the file first.",
  label_name_taken: "This project already has a label with that name.",
  invalid_current_password: "The current password is wrong.",
  sole_owner: "You are the only owner of an organization. Make someone else an owner first.",
  last_owner: "An organization needs at least one owner. Make someone else an owner first.",
  member_not_found: "This person is no longer a member.",
  already_project_member: "This person is already in the project.",
  environment_name_taken: "This project already has an environment with that name.",
  environment_archived: "This environment is archived. Restore it first.",
  environment_limit_reached: "This project has reached the maximum number of environments.",
  environment_not_found: "This environment no longer exists, or you can no longer see it.",
  deployment_in_progress: "A deployment is already running in this environment. Wait for it or cancel it.",
  deployment_finished: "This deployment has already finished.",
  alert_rule_limit_reached: "This project has reached the maximum number of alert rules.",
  automation_limit_reached: "This project has reached the maximum number of automations.",
  team_slug_taken: "Another team already uses this short name.",
  team_archived: "This team is archived. Restore it first.",
  team_not_found: "This team no longer exists, or you can no longer see it.",
  team_member_limit_reached: "This team has reached the maximum number of people.",
  ai_disabled: "The assistant is turned off. Whoever runs Nexus can turn it on.",
  ai_busy: "The assistant is busy. Try again in a moment.",
  ai_unavailable: "The assistant is unavailable. Try again later.",
  unauthenticated: "Your session ended. Reload the page and sign in again.",
  concurrent_update: "Someone else changed this at the same time. Reload the page and try again.",
  issue_not_found: "This issue no longer exists, or you can no longer see it.",
  project_not_found: "This project no longer exists, or you can no longer see it.",
  organization_not_found: "This organization no longer exists, or you are no longer a member.",
  database_unavailable: "Nexus is unavailable for a moment. Try again soon.",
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

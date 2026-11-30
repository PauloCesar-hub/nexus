import { labelOf } from "./issues";

/** Sent on `window` after something was marked as read, so that the bell counts again at once. */
export const NOTIFICATIONS_CHANGED = "nexus:notifications-changed";

type Notification = { type?: string; data?: Record<string, unknown> };

function status(value: unknown): string {
  return typeof value === "string" ? labelOf(value) : "";
}

/** What happened. Types are a closed list in the API: a new one still gets a neutral text here. */
export function describe({ type, data }: Notification): string {
  switch (type) {
    case "ISSUE_ASSIGNED":
      return "You were assigned to this issue";
    case "ISSUE_CREATED":
      return "New issue in a project you are a member of";
    case "ISSUE_STATUS_CHANGED": {
      const [from, to] = [status(data?.from), status(data?.to)];
      return from && to ? `Status changed from ${from} to ${to}` : "Status changed";
    }
    default:
      return "Something changed in this issue";
  }
}

/** The number in an answer from /notifications/count, or null if it is not one. */
export function parseUnread(body: unknown): number | null {
  const unread = body && typeof body === "object" ? (body as { unread?: unknown }).unread : null;
  return typeof unread === "number" && Number.isInteger(unread) && unread >= 0 ? unread : null;
}

export function badgeText(unread: number): string {
  return unread > 99 ? "99+" : String(unread);
}

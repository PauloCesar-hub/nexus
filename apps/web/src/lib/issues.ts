/** What the issue pages show and filter by. Which status changes are allowed is the API's decision (ADR-015). */
export const STATUSES = ["BACKLOG", "TODO", "IN_PROGRESS", "IN_REVIEW", "DONE", "CANCELLED"] as const;
export const PRIORITIES = ["LOW", "MEDIUM", "HIGH", "CRITICAL"] as const;
export const SORTS = [
  { value: "-createdAt", label: "Newest" },
  { value: "createdAt", label: "Oldest" },
  { value: "-updatedAt", label: "Recently updated" },
  { value: "updatedAt", label: "Least recently updated" },
] as const;

const LABELS: Record<string, string> = {
  BACKLOG: "Backlog", TODO: "To do", IN_PROGRESS: "In progress", IN_REVIEW: "In review",
  DONE: "Done", CANCELLED: "Cancelled", LOW: "Low", MEDIUM: "Medium", HIGH: "High", CRITICAL: "Critical",
};

export function labelOf(value: string | undefined): string {
  return value ? LABELS[value] ?? value : "";
}

export type IssueView = "open" | "closed" | "all";
export type IssueFilters = { view: IssueView; status?: string; priority?: string; sort: string; q?: string };

type Query = Record<string, string | string[] | undefined>;

function oneOf(value: unknown, allowed: readonly string[]): string | undefined {
  return typeof value === "string" && allowed.includes(value) ? value : undefined;
}

/** Filters from the URL. Unknown values are ignored, so an edited link still shows a page. */
export function parseFilters(query: Query): IssueFilters {
  const q = typeof query.q === "string" ? query.q.trim().slice(0, 200) : "";
  return {
    view: (oneOf(query.view, ["open", "closed", "all"]) ?? "open") as IssueView,
    status: oneOf(query.status, STATUSES),
    priority: oneOf(query.priority, PRIORITIES),
    sort: oneOf(query.sort, SORTS.map((sort) => sort.value)) ?? "-createdAt",
    q: q || undefined,
  };
}

/** The statuses to ask the API for; undefined = every status. One chosen status wins over the tab. */
export function statusesFor(filters: IssueFilters): string[] | undefined {
  if (filters.status) return [filters.status];
  if (filters.view === "all") return undefined;
  const closed = (status: string) => status === "DONE" || status === "CANCELLED";
  return STATUSES.filter((status) => closed(status) === (filters.view === "closed"));
}

/** A query string with only what differs from the defaults. A filter change never keeps the cursor. */
export function filterQuery(filters: IssueFilters, cursor?: string): string {
  const params = new URLSearchParams();
  if (filters.view !== "open") params.set("view", filters.view);
  if (filters.status) params.set("status", filters.status);
  if (filters.priority) params.set("priority", filters.priority);
  if (filters.sort !== "-createdAt") params.set("sort", filters.sort);
  if (filters.q) params.set("q", filters.q);
  if (cursor) params.set("cursor", cursor);
  return "?" + params.toString();
}

/**
 * Is the page out of date? `seen` is one read of the issue after a live event: the version the
 * page had at that moment, and the version read (null = the read failed, so assume a change). A
 * version that is not NEWER than the page is not a change: it is the caller's own save, or a late
 * read. Labels and comments have no version here: they update by themselves.
 */
export function isOutdated(version: number, seen: { shown: number; now: number | null } | null): boolean {
  if (!seen) return false;
  return seen.now === null ? seen.shown === version : seen.now > version;
}

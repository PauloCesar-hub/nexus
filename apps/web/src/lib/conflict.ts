/**
 * The 409 `version_conflict` UX (ROADMAP 11.1, ADR-002): an edit carries the version it was
 * based on; when someone else changed the issue first, the API refuses it. The client then
 * RELOADS the issue and shows what changed next to what the user wanted, so they can apply
 * their change on top of the new version (a retry with the NEW version) or drop it.
 * Never retried silently: that would overwrite the other person's change unseen.
 */
export type IssueFields = {
  title: string; description: string; priority: string; status: string;
  assigneeId: string;   // "" = no one
};

export type EditState =
  | { kind: "idle" }
  | { kind: "error"; message: string }
  // Part of the save went through, then a later part was refused: the form continues on top of
  // the version that part produced, so the next save does not conflict with the caller's own.
  | { kind: "partial"; message: string; current: IssueFields & { version: number }; draft: Partial<IssueFields> }
  | { kind: "conflict"; current: IssueFields & { version: number }; draft: Partial<IssueFields> };

export const idle: EditState = { kind: "idle" };

/** The fields the user changed that the other person ALSO changed to something else. */
export function clashingFields(
  base: IssueFields,
  current: IssueFields,
  draft: Partial<IssueFields>,
): (keyof IssueFields)[] {
  return (Object.keys(draft) as (keyof IssueFields)[]).filter(
    (field) => draft[field] !== undefined && current[field] !== base[field] && current[field] !== draft[field],
  );
}

/** Only what the user actually changed relative to the version they started from. */
export function changedFields(base: IssueFields, edited: IssueFields): Partial<IssueFields> {
  const draft: Partial<IssueFields> = {};
  for (const field of Object.keys(edited) as (keyof IssueFields)[]) {
    if (edited[field] !== base[field]) draft[field] = edited[field];
  }
  return draft;
}

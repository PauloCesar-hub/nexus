export type Comment = {
  id: string; body: string; authorId?: string; authorName: string; createdAt: string; updatedAt?: string; version?: number;
};

/** Both lists without duplicates, oldest first. For the same comment, `newer` wins. */
export function mergeComments(older: Comment[], newer: Comment[]): Comment[] {
  const byId = new Map<string, Comment>();
  for (const comment of [...older, ...newer]) byId.set(comment.id, comment);
  return [...byId.values()].sort((a, b) =>
    Date.parse(a.createdAt) - Date.parse(b.createdAt) || a.id.localeCompare(b.id));
}

export type Comment = {
  id: string; body: string; authorId?: string; authorName: string; createdAt: string; updatedAt?: string; version?: number;
};

export type CommentPage = { items: Comment[]; nextCursor?: string };

/**
 * The list after the pages on screen were read again. A comment missing from them was deleted,
 * EXCEPT one in `unseen`: the person wrote it here and no read has returned it yet, because it
 * belongs to a page that is not loaded. A complete read has every comment, so it decides alone.
 */
export function reconcile(
  current: Comment[], read: Comment[], complete: boolean, unseen: ReadonlySet<string>,
): Comment[] {
  return mergeComments(complete ? [] : current.filter((comment) => unseen.has(comment.id)), read);
}

/** Both lists without duplicates, oldest first. For the same comment, `newer` wins. */
export function mergeComments(older: Comment[], newer: Comment[]): Comment[] {
  const byId = new Map<string, Comment>();
  for (const comment of [...older, ...newer]) byId.set(comment.id, comment);
  return [...byId.values()].sort((a, b) =>
    Date.parse(a.createdAt) - Date.parse(b.createdAt) || a.id.localeCompare(b.id));
}

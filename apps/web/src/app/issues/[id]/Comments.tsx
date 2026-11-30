"use client";

import { useEffect, useRef, useState, useTransition } from "react";
import { mergeComments, type Comment } from "@/lib/comments";
import { Icon } from "@/ui/icons";
import { Avatar, TimeAgo } from "@/ui/parts";
import { addComment, readComments } from "./actions";
import { useCommentChanges } from "./IssueLive";

const UNKNOWN = "The comment could not be confirmed. Try again with the same text.";

/**
 * The comments, kept apart from the editor: adding or receiving one never renders the page again,
 * so unsaved changes to the issue survive. Bodies are plain text (ADR-016).
 */
export function Comments({ issueId, initialKey, initial, initialCursor, me, readOnly }: {
  issueId: string; initialKey: string; initial: Comment[]; initialCursor?: string; me: { id: string; name: string }; readOnly: boolean;
}) {
  const [comments, setComments] = useState(initial);
  const [cursor, setCursor] = useState(initialCursor);
  const [body, setBody] = useState("");
  const [draftKey] = useState(initialKey);
  const [revision, setRevision] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [pending, start] = useTransition();
  const changes = useCommentChanges();
  const lastRead = useRef(0);

  useEffect(() => {
    // With more pages to load, the newest comments are not on screen anyway: "Show more" gets them.
    if (changes === 0 || cursor) return;
    const read = ++lastRead.current;
    readComments(issueId).then((page) => {
      if (!page || read !== lastRead.current) return;   // failed, or a newer read is on its way
      // Everything fits in one page: what it does not contain was deleted. Otherwise, only add.
      if (page.nextCursor) setComments((current) => mergeComments(current, page.items));
      else setComments(page.items);
    }).catch(() => undefined);
  }, [changes, cursor, issueId]);

  function more() {
    start(async () => {
      const page = await readComments(issueId, cursor).catch(() => null);
      if (!page) {
        setError("The comments could not be loaded. Try again.");
        return;
      }
      setError(null);
      setComments((current) => mergeComments(current, page.items));
      setCursor(page.nextCursor);
    });
  }

  function submit() {
    // The key stays the same until the text changes, so a retry cannot add it twice (ADR-028).
    const form = new FormData();
    form.set("issueId", issueId);
    form.set("body", body);
    form.set("requestKey", draftKey + ":" + revision);
    start(async () => {
      const state = await addComment({ error: null }, form).catch(() => ({ error: UNKNOWN, added: undefined }));
      setError(state.error);
      const added = state.added;
      if (!added) return;
      lastRead.current++;   // a read that started before this comment existed must not remove it
      setComments((current) => current.some((comment) => comment.id === added.id) ? current : mergeComments(current, [
        { id: added.id, body: added.body, authorId: me.id, authorName: me.name, createdAt: new Date().toISOString() },
      ]));
      setBody("");
      setRevision((current) => current + 1);
    });
  }

  return (
    <section className="issue-comments" aria-labelledby="comments-title">
      <h2 id="comments-title" style={{ margin: "8px 0 12px" }}><Icon name="comment" /> Comments</h2>
      {comments.length === 0 && <p className="muted">No comments yet.</p>}
      {comments.map((comment) => (
        <article key={comment.id} className="post comment">
          <div className="post-head">
            <Avatar name={comment.authorName} seed={comment.authorId} size={24} />
            <strong>{comment.authorName}</strong>
            <span className="muted">
              commented <TimeAgo iso={comment.createdAt} />{(comment.version ?? 0) > 0 && " - edited"}
            </span>
          </div>
          <div className="post-body">{comment.body}</div>
        </article>
      ))}
      {cursor && (
        <div className="pager">
          <button type="button" className="secondary" disabled={pending} onClick={more}>Show more comments</button>
        </div>
      )}
      {!readOnly && (
        <form className="comment-form" onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}>
          <label>
            Add a comment
            <textarea name="body" value={body} required maxLength={10000} disabled={pending}
              placeholder="Plain text" onChange={(event) => {
                setBody(event.target.value);
                setRevision((current) => current + 1);
              }} />
          </label>
          {error && <p className="error" role="alert">{error}</p>}
          <div className="actions">
            <button type="submit" disabled={pending || !body.trim()}>{pending ? "Sending..." : "Comment"}</button>
          </div>
        </form>
      )}
      {readOnly && error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}

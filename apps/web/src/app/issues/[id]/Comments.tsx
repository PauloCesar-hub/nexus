"use client";

import { useEffect, useRef, useState, useTransition } from "react";
import { mergeComments, type Comment } from "@/lib/comments";
import { Icon } from "@/ui/icons";
import { Avatar, TimeAgo } from "@/ui/parts";
import { addComment, deleteComment, editComment, readComments } from "./actions";
import { useIssueChanges } from "./IssueLive";

/**
 * One comment being edited. `version` is the one the edit STARTED from: live updates change the
 * list, never this, so the API still refuses an edit that would overwrite an unseen change.
 */
type Editing = { comment: Comment; version: number; body: string; current?: string; error?: string };

const UNKNOWN = "The comment could not be confirmed. Try again with the same text.";

/**
 * The comments, kept apart from the editor: adding or receiving one never renders the page again,
 * so unsaved changes to the issue survive. Bodies are plain text (ADR-016).
 */
export function Comments({ issueId, initialKey, initial, initialCursor, me, readOnly, mayManage }: {
  issueId: string; initialKey: string; initial: Comment[]; initialCursor?: string; me: { id: string; name: string };
  readOnly: boolean; mayManage: boolean;
}) {
  const [comments, setComments] = useState(initial);
  const [cursor, setCursor] = useState(initialCursor);
  const [body, setBody] = useState("");
  const [draftKey] = useState(initialKey);
  const [revision, setRevision] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [pending, start] = useTransition();
  const { comments: changes } = useIssueChanges();
  const lastRead = useRef(0);
  const [editing, setEditing] = useState<Editing | null>(null);
  const [deleting, setDeleting] = useState<string | null>(null);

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

  function saveEdit(edit: Editing) {
    start(async () => {
      const result = await editComment(issueId, edit.comment.id, edit.body, edit.version)
        .catch(() => ({ kind: "error" as const, message: UNKNOWN }));
      if (result.kind === "error") {
        setEditing({ ...edit, error: result.message });
      } else if (result.kind === "conflict") {
        // The text stays. Saving again replaces the version that is now SHOWN, never an unseen one.
        setEditing({ ...edit, version: result.current.version ?? 0, current: result.current.body, error: undefined });
      } else {
        lastRead.current++;   // an older read must not bring the old text back
        setComments((list) => list.map((comment) => comment.id === edit.comment.id
          ? { ...comment, body: edit.body, version: result.version } : comment));
        setEditing(null);
      }
    });
  }

  function remove(id: string) {
    start(async () => {
      const message = await deleteComment(issueId, id).catch(() => "The comment could not be deleted. Try again.");
      setError(message);
      setDeleting(null);
      if (message) return;
      lastRead.current++;
      setComments((list) => list.filter((comment) => comment.id !== id));
    });
  }

  // A comment deleted elsewhere while being edited here stays on screen, so its text is not lost.
  const shown = editing && !comments.some((comment) => comment.id === editing.comment.id)
    ? mergeComments(comments, [editing.comment]) : comments;

  return (
    <section className="issue-comments" aria-labelledby="comments-title">
      <h2 id="comments-title" style={{ margin: "8px 0 12px" }}><Icon name="comment" /> Comments</h2>
      {shown.length === 0 && <p className="muted">No comments yet.</p>}
      {shown.map((comment) => (
        <article key={comment.id} className="post comment">
          <div className="post-head">
            <Avatar name={comment.authorName} seed={comment.authorId} size={24} />
            <strong>{comment.authorName}</strong>
            <span className="muted">
              commented <TimeAgo iso={comment.createdAt} />{(comment.version ?? 0) > 0 && " - edited"}
            </span>
            {!readOnly && (comment.authorId === me.id || mayManage) && editing?.comment.id !== comment.id && (
              <span className="post-actions">
                {deleting === comment.id ? (
                  <>
                    <span>Delete this comment?</span>
                    <button type="button" className="danger" disabled={pending} onClick={() => remove(comment.id)}>
                      Yes, delete
                    </button>
                    <button type="button" className="secondary" disabled={pending} onClick={() => setDeleting(null)}>
                      No
                    </button>
                  </>
                ) : (
                  <>
                    {/* Only the author edits. One edit at a time: opening another would discard this one. */}
                    {comment.authorId === me.id && (
                    <button type="button" className="secondary" disabled={pending || editing !== null}
                      aria-label="Edit comment"
                      onClick={() => setEditing({ comment, version: comment.version ?? 0, body: comment.body })}>
                      Edit
                    </button>
                    )}
                    <button type="button" className="secondary" disabled={pending} aria-label="Delete comment"
                      onClick={() => setDeleting(comment.id)}>
                      Delete
                    </button>
                  </>
                )}
              </span>
            )}
          </div>
          {editing?.comment.id === comment.id ? (
            <form className="post-edit" onSubmit={(event) => {
              event.preventDefault();
              saveEdit(editing);
            }}>
              {editing.current !== undefined && (
                <div className="conflict" role="alert">
                  <p><strong>This comment changed while you were editing it.</strong> It now says:</p>
                  <div className="quoted">{editing.current}</div>
                  <p>Saving replaces that text with yours. Cancel keeps it.</p>
                </div>
              )}
              {editing.error && <p className="error" role="alert">{editing.error}</p>}
              <textarea name="edited" aria-label="Edit comment" value={editing.body} required maxLength={10000}
                disabled={pending} onChange={(event) => setEditing({ ...editing, body: event.target.value })} />
              <div className="actions">
                <button type="button" className="secondary" disabled={pending} onClick={() => {
                  const { current, version } = editing;
                  if (current !== undefined) {
                    setComments((list) => list.map((c) => c.id === comment.id && (c.version ?? 0) < version
                      ? { ...c, body: current, version } : c));
                  }
                  setEditing(null);
                }}>
                  Cancel
                </button>
                <button type="submit" disabled={pending || !editing.body.trim()}>
                  {pending ? "Saving..." : editing.current !== undefined ? "Replace with my text" : "Save comment"}
                </button>
              </div>
            </form>
          ) : <div className="post-body">{comment.body}</div>}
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

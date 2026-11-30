"use client";

import { useActionState, useState, type ReactNode } from "react";
import { clashingFields, idle, type EditState, type IssueFields } from "@/lib/conflict";
import { labelOf, PRIORITIES, STATUSES } from "@/lib/issues";
import { Icon } from "@/ui/icons";
import { Avatar } from "@/ui/parts";
import { saveIssue } from "./actions";

const FORM = "issue-editor";

/**
 * Edits title, description, priority and status. The form always carries the version and the
 * values it was rendered with ("base_*"), so the server sends only what changed. After a 409
 * the form is re-rendered on top of the NEW version with the user's changes pre-filled.
 *
 * Title and description are read first and edited on request. Status and priority sit in the
 * side column but belong to the same form (`form=`), so there is one save and one version check.
 */
export function IssueEditor({ id, version, issue, readOnly, author, authorId, children }: {
  id: string; version: number; issue: IssueFields; readOnly: boolean;
  author: string; authorId?: string; children: ReactNode;
}) {
  const [wantsEdit, setWantsEdit] = useState(false);
  const [state, action, pending] = useActionState<EditState, FormData>(saveIssue, idle);

  const conflict = state.kind === "conflict" ? state : null;
  const base = conflict ? conflict.current : issue;
  const baseVersion = conflict ? conflict.current.version : version;
  const values: IssueFields = conflict ? { ...conflict.current, ...conflict.draft } : issue;
  const clashes = conflict ? clashingFields(issue, conflict.current, conflict.draft) : [];

  const editing = !readOnly && (wantsEdit || conflict !== null);

  return (
    <>
    {/* key: a new base version re-mounts the inputs with the new defaults */}
    <form action={action} key={`form-${baseVersion}`} id={FORM} className="issue-body">
      {conflict && (
        <div className="conflict" role="alert">
          <p>
            <strong>Someone else changed this issue while you were editing it.</strong> It has been reloaded
            (version {conflict.current.version}). Your changes are filled in below on top of the new version -
            review them and save again, or discard them.
          </p>
          {clashes.length > 0 && (
            <ul>
              {clashes.map((field) => (
                <li key={field}>
                  <strong>{field}</strong>: now &ldquo;{conflict.current[field]}&rdquo;, you wanted &ldquo;
                  {conflict.draft[field]}&rdquo;
                </li>
              ))}
            </ul>
          )}
          <a href={`/issues/${id}`}>Discard my changes</a>
        </div>
      )}
      {state.kind === "error" && <p className="error" role="alert">{state.message}</p>}

      <input type="hidden" name="id" value={id} />
      <input type="hidden" name="expectedVersion" value={baseVersion} />
      {(Object.keys(base) as (keyof IssueFields)[])
        .filter((f) => f !== ("version" as keyof IssueFields))
        .map((f) => <input key={f} type="hidden" name={`base_${f}`} value={String(base[f] ?? "")} />)}

      <div className="post">
        <div className="post-head">
          <Avatar name={author} seed={authorId} size={24} />
          <strong>{author}</strong>
          {!editing && !readOnly && (
            <button type="button" className="secondary push" onClick={() => setWantsEdit(true)}>
              <Icon name="pencil" />Edit
            </button>
          )}
        </div>
        {editing ? (
          <div className="post-edit">
            <label>
              Title <input name="title" defaultValue={values.title} required maxLength={255} />
            </label>
            <label>
              Description <textarea name="description" defaultValue={values.description} maxLength={10000} rows={10} />
            </label>
            <div className="actions">
              {!conflict && (
                <button type="button" className="secondary" disabled={pending} onClick={() => setWantsEdit(false)}>
                  Cancel
                </button>
              )}
              <button type="submit" disabled={pending}>
                {pending ? "Saving..." : conflict ? "Save on top of the new version" : "Save"}
              </button>
            </div>
          </div>
        ) : (
          <>
            <input type="hidden" name="title" value={issue.title} />
            <input type="hidden" name="description" value={issue.description} />
            <div className="post-body issue-description">
              {issue.description || <span className="muted">No description.</span>}
            </div>
          </>
        )}
      </div>
    </form>
    <aside className="issue-side" key={`side-${baseVersion}`} aria-label="Details">
      {!readOnly && (
        <div>
          <label>
            Status
            <select name="status" form={FORM} defaultValue={values.status}>
              {STATUSES.map((s) => <option key={s} value={s}>{labelOf(s)}</option>)}
            </select>
          </label>
          <label>
            Priority
            <select name="priority" form={FORM} defaultValue={values.priority}>
              {PRIORITIES.map((p) => <option key={p} value={p}>{labelOf(p)}</option>)}
            </select>
          </label>
          {!editing && (
            <button type="submit" form={FORM} className="secondary" disabled={pending}>
              {pending ? "Updating..." : "Update"}
            </button>
          )}
        </div>
      )}
      {children}
    </aside>
    </>
  );
}

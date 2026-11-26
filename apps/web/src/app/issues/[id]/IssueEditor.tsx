"use client";

import { useActionState } from "react";
import { clashingFields, idle, type EditState, type IssueFields } from "@/lib/conflict";
import { saveIssue } from "./actions";

const STATUSES = ["BACKLOG", "TODO", "IN_PROGRESS", "IN_REVIEW", "DONE", "CANCELLED"];
const PRIORITIES = ["LOW", "MEDIUM", "HIGH", "CRITICAL"];

/**
 * Edits title, description, priority and status. The form always carries the version and the
 * values it was rendered with ("base_*"), so the server sends only what changed. After a 409
 * the form is re-rendered on top of the NEW version with the user's changes pre-filled.
 */
export function IssueEditor({ id, version, issue }: { id: string; version: number; issue: IssueFields }) {
  const [state, action, pending] = useActionState<EditState, FormData>(saveIssue, idle);

  const conflict = state.kind === "conflict" ? state : null;
  const base = conflict ? conflict.current : issue;
  const baseVersion = conflict ? conflict.current.version : version;
  const values: IssueFields = conflict ? { ...conflict.current, ...conflict.draft } : issue;
  const clashes = conflict ? clashingFields(issue, conflict.current, conflict.draft) : [];

  return (
    // key: a new base version re-mounts the inputs with the new defaults
    <form action={action} key={baseVersion}>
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

      <label>
        Title <input name="title" defaultValue={values.title} required maxLength={255} />
      </label>
      <label>
        Description <textarea name="description" defaultValue={values.description} maxLength={10000} />
      </label>
      <label>
        Priority{" "}
        <select name="priority" defaultValue={values.priority}>
          {PRIORITIES.map((p) => <option key={p}>{p}</option>)}
        </select>
      </label>
      <label>
        Status{" "}
        <select name="status" defaultValue={values.status}>
          {STATUSES.map((s) => <option key={s}>{s}</option>)}
        </select>
      </label>
      <button type="submit" disabled={pending}>{pending ? "Saving..." : conflict ? "Save on top of the new version" : "Save"}</button>
    </form>
  );
}

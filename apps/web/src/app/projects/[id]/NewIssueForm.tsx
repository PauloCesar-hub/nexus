"use client";

import { useActionState, useState } from "react";
import { createIssue, type CreateState } from "./actions";

export function NewIssueForm({ projectId, initialKey }: { projectId: string; initialKey: string }) {
  const [state, action, pending] = useActionState<CreateState, FormData>(createIssue, { error: null });
  const [draftKey] = useState(initialKey);
  const [revision, setRevision] = useState(0);
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  return (
    <form action={action}>
      <input type="hidden" name="projectId" value={projectId} />
      <input type="hidden" name="requestKey" value={draftKey + ":" + revision} />
      <label>
        Title <input name="title" required maxLength={255} value={title} disabled={pending} onChange={(event) => {
          setTitle(event.target.value);
          setRevision((current) => current + 1);
        }} />
      </label>
      <label>
        Description <textarea name="description" maxLength={10000} value={description} disabled={pending}
          onChange={(event) => {
            setDescription(event.target.value);
            setRevision((current) => current + 1);
          }} />
      </label>
      {state.error && <p className="error" role="alert">{state.error}</p>}
      <button type="submit" disabled={pending}>Create issue</button>
    </form>
  );
}

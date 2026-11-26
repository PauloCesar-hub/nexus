"use client";

import { useActionState } from "react";
import { createIssue, type CreateState } from "./actions";

export function NewIssueForm({ projectId }: { projectId: string }) {
  const [state, action, pending] = useActionState<CreateState, FormData>(createIssue, { error: null });
  return (
    <form action={action}>
      <input type="hidden" name="projectId" value={projectId} />
      <label>
        Title <input name="title" required maxLength={255} />
      </label>
      <label>
        Description <textarea name="description" maxLength={10000} />
      </label>
      {state.error && <p className="error" role="alert">{state.error}</p>}
      <button type="submit" disabled={pending}>Create issue</button>
    </form>
  );
}

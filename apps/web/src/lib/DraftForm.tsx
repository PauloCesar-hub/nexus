"use client";

import { useActionState, useState } from "react";
import type { DraftState } from "./draft";

export type DraftField = {
  name: string;
  label: string;
  hint?: string;
  type?: "text" | "email" | "color" | "number";
  multiline?: boolean;
  maxLength?: number;
  minLength?: number;
  pattern?: string;
  optional?: boolean;
  initial?: string;
  options?: { value: string; label: string }[];
};

function initialValues(fields: DraftField[]): Record<string, string> {
  return Object.fromEntries(fields.map((field) => [field.name, field.initial ?? ""]));
}

/**
 * A small create form. The values are controlled, so they survive React's reset after the action,
 * and the request key changes with every edit: the same content keeps the same key (see draft.ts).
 * Once the API CONFIRMS the creation, the form is cleared and gets a new key: sending the same text
 * again is then a new thing, not a retry.
 */
export function DraftForm({ action, fields, hidden = {}, initialKey, submit }: {
  action: (state: DraftState, form: FormData) => Promise<DraftState>;
  fields: DraftField[];
  hidden?: Record<string, string>;
  initialKey: string;
  submit: string;
}) {
  const [draftKey] = useState(initialKey);
  const [revision, setRevision] = useState(0);
  const [values, setValues] = useState<Record<string, string>>(
    () => initialValues(fields),
  );
  const [state, run, pending] = useActionState<DraftState, FormData>(async (previous, form) => {
    const next = await action(previous, form);
    if (next.done) {
      setValues(initialValues(fields));
      setRevision((current) => current + 1);
    }
    return next;
  }, { error: null });
  return (
    <form action={run}>
      {Object.entries(hidden).map(([name, value]) => <input key={name} type="hidden" name={name} value={value} />)}
      <input type="hidden" name="requestKey" value={draftKey + ":" + revision} />
      {fields.map((field) => {
        const common = {
          name: field.name,
          value: values[field.name],
          disabled: pending,
          required: !field.optional,
          onChange: (event: { target: { value: string } }) => {
            const value = event.target.value;
            setValues((current) => ({ ...current, [field.name]: value }));
            setRevision((current) => current + 1);
          },
        };
        return (
          <label key={field.name}>
            {field.label}{" "}
            {field.options ? (
              <select {...common}>
                {field.options.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
              </select>
            ) : field.multiline ? (
              <textarea {...common} maxLength={field.maxLength} />
            ) : (
              <input {...common} step={field.type === "number" ? "any" : undefined} type={field.type ?? "text"} maxLength={field.maxLength} minLength={field.minLength}
                pattern={field.pattern} title={field.hint} />
            )}
            {field.hint && <span className="muted"> {field.hint}</span>}
          </label>
        );
      })}
      {state.error && <p className="error" role="alert">{state.error}</p>}
      {state.done && <p className="notice" role="status">{state.done}</p>}
      <button type="submit" disabled={pending}>{submit}</button>
    </form>
  );
}

"use client";

import { useState, useTransition } from "react";
import type { Outcome } from "./change";

export type ChangeField = {
  name: string;
  label: string;
  value: string;
  type?: "text" | "password" | "color";
  maxLength?: number;
  autoComplete?: string;
  hint?: string;
  optional?: boolean;
  options?: { value: string; label: string }[];
};

/**
 * A small form for a CHANGE (see change.ts; new things use DraftForm). Values are controlled, so a
 * refused change keeps what was typed. Passwords are always cleared. Give it a `key` with the
 * saved values (and version), so that it starts again when they change.
 */
export function ChangeForm({ action, fields, submit, done, confirm, danger = false, inline = false }: {
  action: (form: FormData) => Promise<Outcome>;
  fields: ChangeField[]; submit: string; done?: string; confirm?: string; danger?: boolean; inline?: boolean;
}) {
  const [values, setValues] = useState<Record<string, string>>(
    () => Object.fromEntries(fields.map((field) => [field.name, field.value])));
  const [asking, setAsking] = useState(false);
  const [error, setError] = useState<Outcome>(null);
  const [saved, setSaved] = useState(false);
  const [pending, start] = useTransition();

  function set(name: string, value: string) {
    setValues((current) => ({ ...current, [name]: value }));
    setSaved(false);
    setAsking(false);   // what was confirmed has changed
  }

  return (
    <form className={inline ? "inline-form" : undefined} onSubmit={(event) => {
      event.preventDefault();
      if (confirm && !asking) {
        setAsking(true);
        return;
      }
      const form = new FormData();
      for (const field of fields) form.set(field.name, values[field.name]);
      start(async () => {
        const outcome = await action(form);
        setError(outcome);
        setSaved(outcome === null);
        setAsking(false);
        setValues((current) => Object.fromEntries(fields.map((field) =>
          [field.name, field.type === "password" ? "" : current[field.name]])));
      });
    }}>
      {fields.map((field) => {
        const common = {
          name: field.name, value: values[field.name], disabled: pending, required: !field.optional,
          "aria-label": inline ? field.label : undefined,
          onChange: (event: { target: { value: string } }) => set(field.name, event.target.value),
        };
        const control = field.options ? (
          <select {...common}>
            {field.options.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
          </select>
        ) : (
          <input {...common} type={field.type ?? "text"} maxLength={field.maxLength} autoComplete={field.autoComplete} />
        );
        return inline ? <span key={field.name}>{control}</span> : (
          <label key={field.name}>
            {field.label} {control}
            {field.hint && <span className="muted">{field.hint}</span>}
          </label>
        );
      })}
      {error && <p className="error" role="alert">{error}</p>}
      {saved && done && <p className="notice" role="status">{done}</p>}
      <span className="action">
        {asking && <span>{confirm}</span>}
        <button type="submit" className={danger ? "danger" : inline ? "secondary" : undefined} disabled={pending}>
          {pending ? "Saving..." : asking ? "Yes" : submit}
        </button>
        {asking && <button type="button" className="secondary" onClick={() => setAsking(false)}>No</button>}
      </span>
    </form>
  );
}

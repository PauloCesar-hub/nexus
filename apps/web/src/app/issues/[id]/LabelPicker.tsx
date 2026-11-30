"use client";

import Link from "next/link";
import { useEffect, useRef, useState, useTransition } from "react";
import { Icon } from "@/ui/icons";
import { LabelChip } from "@/ui/parts";
import { readLabels, setLabel } from "./actions";
import { useIssueChanges } from "./IssueLive";

export type Label = { id: string; name: string; color?: string };

/**
 * The issue's labels. They have no version (idempotent set membership, ADR-016), so each click is
 * saved at once and live changes are applied here, without touching the editor.
 */
export function LabelPicker({ issueId, projectId, initial, available, readOnly }: {
  issueId: string; projectId: string; initial: Label[]; available: Label[]; readOnly: boolean;
}) {
  const [selected, setSelected] = useState(() => initial.map((label) => label.id));
  const [error, setError] = useState<string | null>(null);
  const [pending, start] = useTransition();
  const { labels: changes } = useIssueChanges();
  const lastRead = useRef(0);

  useEffect(() => {
    if (changes === 0) return;
    const read = ++lastRead.current;
    readLabels(issueId).then((ids) => {
      if (ids && read === lastRead.current) setSelected(ids);
    }).catch(() => undefined);
  }, [changes, issueId]);

  /** Shown at once, and put back if the API refuses. One change at a time (the boxes are disabled). */
  function toggle(id: string, on: boolean) {
    const show = (wanted: boolean) => setSelected((current) =>
      wanted ? [...new Set([...current, id])] : current.filter((label) => label !== id));
    lastRead.current++;   // a read that started before this change must not undo it
    show(on);
    start(async () => {
      const message = await setLabel(issueId, id, on).catch(() => "The label could not be changed. Try again.");
      lastRead.current++;
      setError(message);
      show(message ? !on : on);
    });
  }

  // A label created after this page was loaded is known only from the issue, or not at all.
  const known = new Map([...initial, ...available].map((label) => [label.id, label]));
  return (
    <section className="labels">
      <h2>Labels</h2>
      <div className="label-set">
        {selected.length === 0 && <span className="muted">None</span>}
        {selected.map((id) => (
          <LabelChip key={id} name={known.get(id)?.name ?? "New label"} color={known.get(id)?.color} />
        ))}
      </div>
      {!readOnly && (
        <details className="picker">
          <summary><Icon name="pencil" />Change labels</summary>
          {available.map((label) => (
            <label key={label.id}>
              <input type="checkbox" checked={selected.includes(label.id)} disabled={pending}
                onChange={(event) => toggle(label.id, event.target.checked)} />
              <LabelChip name={label.name} color={label.color} />
            </label>
          ))}
          {available.length === 0 && <p className="muted">This project has no labels yet.</p>}
          <Link href={`/projects/${projectId}/labels`}>All labels</Link>
        </details>
      )}
      {error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}

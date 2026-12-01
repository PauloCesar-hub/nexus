"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import {
  batches, CSV_FIELDS, decodeFile, fromTable, guessMapping, isGitLabCsv, MAX_FILE_BYTES, MAX_PROJECT_LABELS, parseFile,
  uniqueLabels, type Mapping, type Parsed, type Ready, type Table,
} from "@/lib/importer";
import { labelOf } from "@/lib/issues";

type Totals = { created: number; alreadyImported: number; newLabels: string[] };
type Step =
  | { name: "file" }
  | { name: "columns"; table: Table }
  | { name: "preview"; file: Ready; totals: Totals }
  | { name: "done"; totals: Totals };

const SHOWN = 20;
const SOURCES = { GITHUB: "GitHub", GITLAB: "GitLab", CSV: "CSV", NEXUS: "Nexus" };

/**
 * Choose a file, check the columns (CSV only), look at the preview, then import (ADR-074). The file
 * is read in this page. Only the issues in it are sent, in batches, and a batch that is sent again
 * creates nothing new. So after a failure, "Import" simply continues.
 */
export function ImportForm({ projectId, labelCount }: { projectId: string; labelCount: number }) {
  const [step, setStep] = useState<Step>({ name: "file" });
  const [mapping, setMapping] = useState<Mapping | null>(null);
  const [origin, setOrigin] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [progress, setProgress] = useState<string | null>(null);
  const input = useRef<HTMLInputElement>(null);
  const busy = progress !== null;

  function restart() {
    setStep({ name: "file" });
    setError(null);
    if (input.current) input.current.value = "";
  }

  async function open(file: File | undefined) {
    setStep({ name: "file" });
    setError(null);
    if (!file) return;
    if (file.size > MAX_FILE_BYTES) return setError("This file is larger than 20 MB. Split it into smaller files.");
    setProgress("Reading the file...");
    try {
      const text = decodeFile(new Uint8Array(await file.arrayBuffer()));
      if (text === null) setError("Save this file as UTF-8 and choose it again. Otherwise accents would be wrong.");
      else await show(parseFile(text));
    } catch {
      setError("This file could not be read. Choose it again.");
    } finally {
      setProgress(null);
    }
  }

  async function show(parsed: Parsed) {
    setError(null);
    if (parsed.kind === "error") {
      setError(parsed.error);
    } else if (parsed.kind === "table") {
      setMapping(guessMapping(parsed));
      setStep({ name: "columns", table: parsed });
    } else {
      const { totals, failed } = await send(parsed, true);
      if (failed) setError(failed);
      else setStep({ name: "preview", file: parsed, totals });
    }
    setProgress(null);
  }

  /** Sends every batch in order, and stops at the first one that fails. */
  async function send(file: Ready, dryRun: boolean): Promise<{ totals: Totals; failed: string | null }> {
    const totals: Totals = { created: 0, alreadyImported: 0, newLabels: [] };
    let sent = 0;
    for (const items of batches(file.items)) {
      setProgress(`${dryRun ? "Checking" : "Importing"}: ${sent} of ${file.items.length}...`);
      try {
        const response = await fetch(`/projects/${projectId}/import/batch`, {
          method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ source: file.source, dryRun, items }),
        });
        const body = await response.json();
        if (!response.ok) return { totals, failed: String(body.error ?? "Something went wrong.") };
        totals.created += Number(body.created);
        totals.alreadyImported += Number(body.alreadyImported);
        totals.newLabels = uniqueLabels([...totals.newLabels, ...(body.newLabels as unknown[]).map(String)]);
      } catch {
        return { totals, failed: "The connection was lost, or your session ended." };
      }
      sent += items.length;
    }
    return { totals, failed: null };
  }

  async function runImport(file: Ready) {
    setError(null);
    const { totals, failed } = await send(file, false);
    if (failed) {
      setError(`${failed} ${totals.created} ${totals.created === 1 ? "issue was" : "issues were"} confirmed as imported. `
        + "You can import again: the ones already imported are skipped.");
    } else {
      setStep({ name: "done", totals });
    }
    setProgress(null);
  }

  const tooManyLabels = step.name === "preview" && labelCount + step.totals.newLabels.length > MAX_PROJECT_LABELS;

  return (
    <section className="card">
      <h2>Import</h2>
      <label>
        File (JSON or CSV, up to 20 MB and 5,000 issues)
        <input ref={input} type="file" name="file" accept=".json,.csv,.tsv,.txt" disabled={busy}
          onChange={(event) => void open(event.target.files?.[0])} />
      </label>

      {step.name === "columns" && mapping && (
        <form onSubmit={(event) => {
          event.preventDefault();
          void show(fromTable(step.table, mapping, origin));
        }}>
          <p>{step.table.rows.length} {step.table.rows.length === 1 ? "row" : "rows"} found. Check what each column means.</p>
          {CSV_FIELDS.map(({ field, label, required }) => (
            <label key={field}>
              {label}
              <select name={field} value={mapping[field]} required={required} disabled={busy}
                onChange={(event) => setMapping({ ...mapping, [field]: event.target.value })}>
                <option value="">{required ? "Choose a column" : "Not used"}</option>
                {[...new Set(step.table.headers)].filter(Boolean).map((header) => (
                  <option key={header} value={header}>{header}</option>
                ))}
              </select>
              {field === "id" && <span className="muted">An ID that never changes. It stops the same issue from being imported twice.</span>}
            </label>
          ))}
          {!(isGitLabCsv(step.table) && mapping.id === "URL") && (
            <label>
              Where the file comes from
              <input name="origin" value={origin} required maxLength={40} placeholder="jira" disabled={busy}
                onChange={(event) => setOrigin(event.target.value)} />
              <span className="muted">Use the same name every time you import from there. Use a different name for each tool
                or project that numbers its issues separately.</span>
            </label>
          )}
          <button type="submit" disabled={busy}>Preview</button>
        </form>
      )}

      {step.name === "preview" && (
        <div className="import-preview">
          <p className="notice" role="status">
            {SOURCES[step.file.source]}: <strong>{step.totals.created} new</strong>, {step.totals.alreadyImported} already
            imported. Nothing has been imported yet.
          </p>
          {step.totals.newLabels.length > 0 && (
            <p>New labels ({step.totals.newLabels.length}): {step.totals.newLabels.slice(0, SHOWN).join(", ")}
              {step.totals.newLabels.length > SHOWN && ` and ${step.totals.newLabels.length - SHOWN} more`}</p>
          )}
          {step.file.notes.length > 0 && (
            <div className="conflict">
              <strong>Check before you import</strong>
              <ul>{step.file.notes.map((note) => <li key={note}>{note}</li>)}</ul>
            </div>
          )}
          {tooManyLabels && (
            <p className="error" role="alert">This project would have more than {MAX_PROJECT_LABELS} labels. Remove some
              labels from the file first.</p>
          )}
          <p className="muted">
            {step.file.items.length > SHOWN ? `The first ${SHOWN} of ${step.file.items.length} issues in the file:` : "Issues in the file:"}
          </p>
          <ul className="plain-list">
            {step.file.items.slice(0, SHOWN).map((item) => (
              <li key={item.externalId} className="row">
                <div className="row-main">
                  {item.title}
                  <div className="row-meta">
                    {[labelOf(item.status), `${labelOf(item.priority)} priority`, item.createdAt?.slice(0, 10) ?? "",
                      item.labels.map((label) => label.name).join(", ")].filter(Boolean).join(" - ")}
                  </div>
                </div>
              </li>
            ))}
          </ul>
          <span className="action">
            <button type="button" disabled={busy || tooManyLabels || step.totals.created === 0}
              onClick={() => void runImport(step.file)}>
              {step.totals.created === 0 ? "Nothing new to import"
                : `Import ${step.totals.created} ${step.totals.created === 1 ? "issue" : "issues"}`}
            </button>
            <button type="button" className="secondary" disabled={busy} onClick={restart}>Cancel</button>
          </span>
        </div>
      )}

      {step.name === "done" && (
        <p className="notice" role="status">
          Imported {step.totals.created} {step.totals.created === 1 ? "issue" : "issues"}.
          {step.totals.alreadyImported > 0 && ` ${step.totals.alreadyImported} had already been imported.`}{" "}
          <Link href={`/projects/${projectId}?view=all`}>See the issues</Link>
        </p>
      )}
      {progress && <p role="status">{progress} Keep this page open.</p>}
      {error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}

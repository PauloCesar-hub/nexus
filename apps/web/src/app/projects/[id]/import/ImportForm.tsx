"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import {
  batches, CSV_FIELDS, MAX_FILE_BYTES, MAX_PROJECT_LABELS,
  uniqueLabels, type Mapping, type Ready,
} from "@/lib/importer";
import { labelOf } from "@/lib/issues";

import type { ParseReply, ParseRequest } from "./import.worker";

type Totals = { created: number; alreadyImported: number; newLabels: string[] };
type Step =
  | { name: "file" }
  | { name: "columns"; table: Extract<ParseReply, { kind: "columns" }> }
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
  const parser = useRef<Worker | null>(null);
  useEffect(() => () => parser.current?.terminate(), []);
  const busy = progress !== null;

  function restart() {
    parser.current?.terminate();
    parser.current = null;
    setStep({ name: "file" });
    setError(null);
    if (input.current) input.current.value = "";
  }

  function open(file: File | undefined) {
    parser.current?.terminate();
    parser.current = null;
    setStep({ name: "file" });
    setError(null);
    if (!file) return;
    if (file.size > MAX_FILE_BYTES) return setError("This file is larger than 20 MB. Split it into smaller files.");
    setProgress("Reading the file...");
    try {
      const worker = new Worker(new URL("./import.worker.ts", import.meta.url), { type: "module" });
      parser.current = worker;
      let choosingColumns = false;
      worker.onmessage = ({ data }: MessageEvent<ParseReply>) => {
        if (parser.current !== worker) return;
        if (data.kind === "columns") choosingColumns = true;
        void show(data, choosingColumns);
      };
      worker.onerror = () => {
        if (parser.current === worker) {
          restart();
          void show({ kind: "error", error: "This file could not be read. Choose it again." });
        }
      };
      worker.postMessage({ file } satisfies ParseRequest);
    } catch {
      restart();
      void show({ kind: "error", error: "This file could not be read. Choose it again." });
    }
  }

  /**
   * The worker keeps the file's rows, so it must live until a preview WORKS: after a failure, the
   * person checks the same columns again.
   */
  async function show(parsed: ParseReply, choosingColumns = false) {
    setError(null);
    if (parsed.kind === "error") {
      setError(parsed.error);
    } else if (parsed.kind === "columns") {
      setMapping(parsed.mapping);
      setStep({ name: "columns", table: parsed });
    } else {
      const { totals, failed } = await send(parsed, true);
      if (failed) {
        setError(failed);
        // Without columns there is no Preview button: let the same file be chosen again.
        if (!choosingColumns && input.current) input.current.value = "";
      } else {
        parser.current?.terminate();
        parser.current = null;
        setStep({ name: "preview", file: parsed, totals });
      }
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
          setProgress("Reading the selected columns...");
          parser.current?.postMessage({ mapping, origin } satisfies ParseRequest);
        }}>
          <p>{step.table.rowCount} {step.table.rowCount === 1 ? "row" : "rows"} found. Check what each column means.</p>
          {CSV_FIELDS.map(({ field, label, required }) => (
            <label key={field}>
              {label}
              <select name={field} value={mapping[field] ?? ""} required={required} disabled={busy}
                onChange={(event) => setMapping({ ...mapping, [field]: event.target.value === "" ? null : Number(event.target.value) })}>
                <option value="">{required ? "Choose a column" : "Not used"}</option>
                {step.table.headers.map((header, index) => header && (
                  <option key={index} value={index}>
                    {header}{step.table.headers.indexOf(header) !== step.table.headers.lastIndexOf(header) && ` (column ${index + 1})`}
                  </option>
                ))}
              </select>
              {field === "id" && <span className="muted">An ID that never changes. It stops the same issue from being imported twice.</span>}
            </label>
          ))}
          {!(step.table.gitLab && mapping.id !== null && step.table.headers[mapping.id] === "URL") && (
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

"use client";

import { useState } from "react";
import { PARTIAL } from "@/lib/importer";

/**
 * Downloads the project's issues. A large project comes in parts, one click each (browsers block
 * several downloads in a row), and it always says whether something is still missing.
 */
export function ExportIssues({ projectId }: { projectId: string }) {
  const [cursor, setCursor] = useState<string | null>(null);
  const [part, setPart] = useState(1);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const url = `/projects/${projectId}/export${cursor ? `?cursor=${cursor}` : ""}`;

  async function download() {
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(url);
      if (!response.ok || response.redirected) throw new Error("Could not download issues.");
      const next = response.headers.get("X-Nexus-Next-Cursor");
      const name = response.headers.get("Content-Disposition")?.match(/filename="([^"]+)"/)?.[1] ?? "nexus-issues.json";
      const objectUrl = URL.createObjectURL(await response.blob());
      const link = document.createElement("a");
      link.href = objectUrl;
      link.download = name.replace(`${PARTIAL}.json`, `-part-${part}.json`);
      link.click();
      setTimeout(() => URL.revokeObjectURL(objectUrl), 1000);
      setDone(next ? null : part > 1 ? `The export is complete, in ${part} files. Import all of them.` : null);
      setCursor(next);
      setPart(next ? part + 1 : 1);
    } catch {
      setError("Could not download issues. Try again.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <a className="button secondary" href={url} download aria-disabled={busy} onClick={(event) => {
        event.preventDefault();
        if (!busy) void download();
      }}>{busy ? "Preparing download…" : cursor ? `Download export part ${part}` : "Export issues"}</a>
      {cursor && (
        <span role="status"><strong>The export is not complete.</strong> It has more issues: download part {part} too,
          before you leave this page.</span>
      )}
      {done && <span role="status">{done}</span>}
      {error && <span className="error" role="alert">{error}</span>}
    </>
  );
}

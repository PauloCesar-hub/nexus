"use client";

import { useRouter } from "next/navigation";
import { createContext, useContext, useRef, useState, type ReactNode } from "react";
import { isOutdated } from "@/lib/issues";
import { useProjectActivity } from "@/lib/useProjectActivity";
import { readVersion } from "./actions";

const Changes = createContext({ comments: 0, labels: 0 });

/** Counts the comment and label events on this issue, so those parts know when to read again. */
export function useIssueChanges() {
  return useContext(Changes);
}

/**
 * The issue page's ONE live stream (a browser gets only a few, ADR-058).
 *
 * - A comment or label event only makes that part read again: the editor is not touched.
 * - Any other change is ANNOUNCED, never applied by itself: rendering the page again would reset
 *   the editor. Events carry no author (ids only), so the version is read and compared with this
 *   page's: the caller's own save is not announced. If that read fails, the change is announced:
 *   a needless notice is better than a missed one.
 */
export function IssueLive({ projectId, issueId, version, children }: {
  projectId: string; issueId: string; version: number; children: ReactNode;
}) {
  const router = useRouter();
  const [changes, setChanges] = useState({ comments: 0, labels: 0 });
  const reads = useRef(0);
  const [latest, setLatest] = useState<{ shown: number; now: number | null } | null>(null);
  useProjectActivity(projectId, (activity) => {
    if (activity.issueId !== issueId) return;
    if (activity.type.startsWith("Comment")) {
      setChanges((current) => ({ ...current, comments: current.comments + 1 }));
      return;
    }
    if (activity.type.startsWith("IssueLabel")) {
      setChanges((current) => ({ ...current, labels: current.labels + 1 }));
      return;
    }
    const read = ++reads.current;
    readVersion(issueId).catch(() => null).then((now) => {
      if (read === reads.current) setLatest({ shown: version, now });   // only the newest read counts
    });
  });
  return (
    <Changes.Provider value={changes}>
      {isOutdated(version, latest) && (
        <div className="notice live-notice" role="status">
          This issue has changed since you opened it. Reloading discards edits you have not saved.{" "}
          <button type="button" className="secondary" onClick={() => {
            setLatest(null);
            router.refresh();
          }}>
            Reload
          </button>
        </div>
      )}
      {children}
    </Changes.Provider>
  );
}

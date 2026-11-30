"use client";

import { useRouter } from "next/navigation";
import { createContext, useContext, useRef, useState, type ReactNode } from "react";
import { isOutdated } from "@/lib/issues";
import { useProjectActivity } from "@/lib/useProjectActivity";
import { readStamp } from "./actions";

const CommentChanges = createContext(0);

/** Counts the comment events on this issue, so the comments know when to read again. */
export function useCommentChanges(): number {
  return useContext(CommentChanges);
}

/**
 * The issue page's ONE live stream (a browser gets only a few, ADR-058).
 *
 * - A comment event only makes the comments read again: the editor is not touched.
 * - Any other change is ANNOUNCED, never applied by itself: rendering the page again would reset
 *   the editor. Events carry no author (ids only), so the issue is read and compared with what
 *   this page shows: the caller's own save is not announced as someone else's. If that read
 *   fails, the change is announced: a needless notice is better than a missed one.
 */
export function IssueLive({ projectId, issueId, stamp, children }: {
  projectId: string; issueId: string; stamp: string; children: ReactNode;
}) {
  const router = useRouter();
  const [commentChanges, setCommentChanges] = useState(0);
  const reads = useRef(0);
  const [latest, setLatest] = useState<{ shown: string; now: string | null } | null>(null);
  useProjectActivity(projectId, (activity) => {
    if (activity.issueId !== issueId) return;
    if (activity.type.startsWith("Comment")) {
      setCommentChanges((count) => count + 1);
      return;
    }
    const read = ++reads.current;
    readStamp(issueId).catch(() => null).then((now) => {
      if (read === reads.current) setLatest({ shown: stamp, now });   // only the newest read counts
    });
  });
  const changed = isOutdated(stamp, latest);   // while rendering, so the caller's own save clears it
  return (
    <CommentChanges.Provider value={commentChanges}>
      {changed && (
        <div className="notice" role="status">
          This issue was just changed by someone else. Reloading discards edits you have not saved.{" "}
          <button type="button" className="secondary" onClick={() => {
            setLatest(null);
            router.refresh();
          }}>
            Reload
          </button>
        </div>
      )}
      {children}
    </CommentChanges.Provider>
  );
}

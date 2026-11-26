"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { useProjectActivity } from "@/lib/useProjectActivity";

/**
 * On the issue page a change by someone else is ANNOUNCED, never applied by itself: re-rendering
 * would reset the editor and lose what the user is typing. Saving anyway still goes through the
 * 409 flow (ADR-057).
 */
export function LiveIssueNotice({ projectId, issueId }: { projectId: string; issueId: string }) {
  const router = useRouter();
  const [changed, setChanged] = useState(false);
  useProjectActivity(projectId, (activity) => {
    if (activity.issueId === issueId) setChanged(true);
  });
  if (!changed) return null;
  return (
    <div className="notice" role="status">
      This issue was just changed by someone else.{" "}
      <button
        type="button"
        onClick={() => {
          setChanged(false);
          router.refresh();
        }}
      >
        Reload
      </button>
    </div>
  );
}

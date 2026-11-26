"use client";

import { useRouter } from "next/navigation";
import { useRef } from "react";
import { useProjectActivity } from "@/lib/useProjectActivity";

/** Re-renders the issue list when the project changes (debounced: a burst = one refresh). */
export function LiveRefresh({ projectId }: { projectId: string }) {
  const router = useRouter();
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const status = useProjectActivity(projectId, () => {
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => router.refresh(), 400);
  });
  return <p className="muted" data-live={status}>Live updates: {status}</p>;
}

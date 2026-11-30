"use client";

import { EmptyState } from "@/ui/parts";

/** Never shows the error itself: it may contain internal details. */
export default function ErrorPage({ retry }: { error: unknown; retry: () => void }) {
  return (
    <EmptyState icon="issue" title="Something went wrong">
      <p>Nexus may be unavailable for a moment.</p>
      <button type="button" onClick={() => retry()}>Try again</button>
    </EmptyState>
  );
}

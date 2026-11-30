"use client";

import { useRouter } from "next/navigation";
import { useEffect, useRef } from "react";

const EVERY_MS = 2_000;
const MAX_REFRESHES = 30;

/**
 * Reads the page again while a deployment runs: at most about one minute, and only while the tab is
 * visible. Bounded on purpose: these refreshes go through proxy.ts, which can renew the session, and
 * a forgotten tab must not keep it alive (ADR-070). Only for pages without a form.
 */
export function RefreshWhileRunning() {
  const router = useRouter();
  const done = useRef(0);
  useEffect(() => {
    const timer = setInterval(() => {
      if (document.visibilityState !== "visible") return;
      if (++done.current > MAX_REFRESHES) clearInterval(timer);
      else router.refresh();
    }, EVERY_MS);
    return () => clearInterval(timer);
  }, [router]);
  return <p className="muted" role="status">Updating for up to a minute. After that, reload the page.</p>;
}

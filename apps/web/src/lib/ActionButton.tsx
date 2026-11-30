"use client";

import { useState, useTransition, type ReactNode } from "react";
import type { Outcome } from "./change";

/**
 * A button for one change. With `confirm`, the first click only asks, and says what will happen.
 * The action is a Server Action with its ids already bound; the API decides whether it is allowed.
 */
export function ActionButton({ action, confirm, danger = false, children }: {
  action: () => Promise<Outcome>; confirm?: string; danger?: boolean; children: ReactNode;
}) {
  const [asking, setAsking] = useState(false);
  const [error, setError] = useState<Outcome>(null);
  const [pending, start] = useTransition();
  const style = danger ? "danger" : "secondary";

  function run() {
    start(async () => {
      const outcome = await action();
      setError(outcome);
      setAsking(false);
    });
  }

  return (
    <span className="action">
      {error && <span className="error-text" role="alert">{error}</span>}
      {asking ? (
        <>
          <span>{confirm}</span>
          <button type="button" className={style} disabled={pending} onClick={run}>{pending ? "Working..." : "Yes"}</button>
          <button type="button" className="secondary" disabled={pending} onClick={() => setAsking(false)}>No</button>
        </>
      ) : (
        <button type="button" className={style} disabled={pending} onClick={() => (confirm ? setAsking(true) : run())}>
          {children}
        </button>
      )}
    </span>
  );
}

"use client";

import { useState, useTransition } from "react";
import { NOTIFICATIONS_CHANGED } from "@/lib/notifications";
import { markRead } from "./actions";

/** Without an id: all of them. */
export function ReadButton({ id }: { id?: string }) {
  const [error, setError] = useState<string | null>(null);
  const [pending, start] = useTransition();
  return (
    <span className="read-button">
      {error && <span className="error-text" role="alert">{error}</span>}
      <button type="button" className="secondary" disabled={pending} onClick={() => start(async () => {
        const message = await markRead(id).catch(() => "It could not be marked as read. Try again.");
        setError(message);
        if (!message) window.dispatchEvent(new Event(NOTIFICATIONS_CHANGED));
      })}>
        {id === undefined ? "Mark all as read" : "Mark as read"}
      </button>
    </span>
  );
}

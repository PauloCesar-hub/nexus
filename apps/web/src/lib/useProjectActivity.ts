"use client";

import { useEffect, useRef, useState } from "react";
import { parseActivity, SeenEvents, type LiveActivity } from "./live";

export type LiveStatus = "connecting" | "live" | "unavailable";

/**
 * Listens to /events/projects/{id} (ADR-058) and calls `onActivity` once per NEW event. The
 * browser's EventSource reconnects by itself after the server ends a stream (token renewal);
 * an `end` event means access was refused - then it stops for good.
 */
export function useProjectActivity(projectId: string, onActivity: (a: LiveActivity) => void): LiveStatus {
  const [status, setStatus] = useState<LiveStatus>("connecting");
  const handler = useRef(onActivity);
  useEffect(() => {
    handler.current = onActivity;   // the latest callback, without reconnecting the stream
  });

  useEffect(() => {
    const seen = new SeenEvents();
    const source = new EventSource(`/events/projects/${projectId}`);
    source.onopen = () => setStatus("live");
    source.addEventListener("activity", (e) => {
      const activity = parseActivity((e as MessageEvent<string>).data);
      if (activity && seen.firstTime(activity.eventId)) handler.current(activity);
    });
    source.addEventListener("end", () => {
      source.close();
      setStatus("unavailable");
    });
    source.onerror = () => {
      if (source.readyState === EventSource.CLOSED) setStatus("unavailable");
      else setStatus("connecting");   // reconnecting
    };
    return () => source.close();
  }, [projectId]);

  return status;
}

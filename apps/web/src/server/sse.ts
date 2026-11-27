/**
 * Pure helpers for the realtime bridge (ADR-058). No Next.js imports: unit-tested directly.
 */

import { createHash } from "node:crypto";

/** What the API pushes on /topic/projects/{id} (ADR-031): ids and an event type only. */
export type Activity = { eventId: string; type: string; issueId: string; projectId: string; occurredAt: string };

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const TYPE = /^[A-Za-z]{1,60}$/;
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/;

export function isUuid(value: unknown): value is string {
  return typeof value === "string" && UUID.test(value);
}

/**
 * Rebuilds an activity from a STOMP body with a CLOSED set of fields, each validated. Anything
 * else (extra fields, text, a different project) is dropped: the browser only ever gets ids.
 */
export function sanitizeActivity(body: string, expectedProjectId: string): Activity | null {
  let raw: unknown;
  try {
    raw = JSON.parse(body);
  } catch {
    return null;
  }
  if (!raw || typeof raw !== "object") return null;
  const r = raw as Record<string, unknown>;
  if (!isUuid(r.eventId) || !isUuid(r.issueId) || !isUuid(r.projectId) || r.projectId !== expectedProjectId) {
    return null;
  }
  if (typeof r.type !== "string" || !TYPE.test(r.type) || typeof r.occurredAt !== "string" || !INSTANT.test(r.occurredAt)) {
    return null;
  }
  return { eventId: r.eventId, type: r.type, issueId: r.issueId, projectId: r.projectId, occurredAt: r.occurredAt };
}

/** One SSE frame. `data` is JSON, so it can never contain a raw newline (no frame injection). */
export function sseEvent(name: string, data: unknown, id?: string): string {
  const lines = [];
  if (id) lines.push(`id: ${id.replace(/[\r\n]/g, "")}`);
  lines.push(`event: ${name.replace(/[^a-z]/g, "")}`);
  lines.push(`data: ${JSON.stringify(data)}`);
  return lines.join("\n") + "\n\n";
}

/**
 * When to end a stream so the browser reconnects with a fresh session: shortly BEFORE the access
 * token expires (after `exp` the API delivers nothing more, ADR-031). Null = no usable expiry.
 */
export function closeDelayMs(expSeconds: number | null, nowMs: number, marginMs = 5_000): number | null {
  if (expSeconds === null) return null;
  return Math.max(0, expSeconds * 1000 - nowMs - marginMs);
}

/**
 * The per-browser key for {@link StreamLimiter}: the browser id cookie, which survives refresh-token
 * rotation. Keyed by the refresh token instead, every refresh granted a NEW budget, and a browser
 * with one live tab plus five opened after a refresh held 6 streams - every HTTP/1.1 connection
 * Chrome allows per host - so no other page of the site could load (found in 12.2's e2e).
 * Fallback for a session that has no browser id yet: the refresh token (the old behaviour).
 */
export function streamKey(browserId: string | undefined, refreshToken: string): string {
  return createHash("sha256").update(browserId ? "browser:" + browserId : "refresh:" + refreshToken).digest("hex");
}

/** Bounds concurrent streams: in total, and per browser ({@link streamKey}). */
export class StreamLimiter {
  private total = 0;
  private readonly perKey = new Map<string, number>();

  constructor(private readonly maxTotal: number, private readonly maxPerKey: number) {}

  /** A release function, or null when a bound is reached. */
  acquire(key: string): (() => void) | null {
    const mine = this.perKey.get(key) ?? 0;
    if (this.total >= this.maxTotal || mine >= this.maxPerKey) return null;
    this.total++;
    this.perKey.set(key, mine + 1);
    let released = false;
    return () => {
      if (released) return;
      released = true;
      this.total--;
      const left = (this.perKey.get(key) ?? 1) - 1;
      if (left <= 0) this.perKey.delete(key);
      else this.perKey.set(key, left);
    };
  }

  inUse(): number {
    return this.total;
  }
}

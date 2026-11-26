import { createHash } from "node:crypto";

export type TokenPair = {
  accessToken: string;
  refreshToken: string;
  expiresInSeconds: number;
  refreshExpiresInSeconds: number;
};

export type RefreshOutcome = { ok: true; tokens: TokenPair } | { ok: false; status: number };

type Entry = { result: Promise<RefreshOutcome>; settledAt: number | null };

/**
 * Single-flight refresh (ADR-020, ADR-057). The API rotates the refresh token on every use and
 * revokes the WHOLE family when a rotated token is presented again - so two concurrent
 * refreshes from the same browser (two tabs, a page plus its prefetches) would log the user out.
 *
 * Every request presenting the same refresh token shares ONE call to the API. The shared
 * result is kept for {@code shareMs} after it settles, for requests the browser sent before it
 * received the new cookies. Keys are SHA-256 hashes; the map is bounded. One process only:
 * several web instances need sticky sessions (documented in ADR-057).
 */
export class RefreshCoordinator {
  private readonly inFlight = new Map<string, Entry>();
  private lastEviction = 0;

  constructor(
    private readonly call: (refreshToken: string, clientIp: string | null) => Promise<RefreshOutcome>,
    private readonly now: () => number = Date.now,
    private readonly shareMs = 10_000,
    private readonly maxEntries = 10_000,
  ) {}

  refresh(refreshToken: string, clientIp: string | null = null): Promise<RefreshOutcome> {
    this.evict();
    const key = createHash("sha256").update(refreshToken).digest("hex");
    const existing = this.inFlight.get(key);
    if (existing) {
      return existing.result;
    }
    if (this.inFlight.size >= this.maxEntries) {
      return Promise.resolve({ ok: false, status: 503 });   // bounded: refuse rather than grow
    }
    const entry: Entry = { result: Promise.resolve({ ok: false, status: 500 }), settledAt: null };
    entry.result = this.call(refreshToken, clientIp)
      .catch((): RefreshOutcome => ({ ok: false, status: 502 }))
      .finally(() => {
        entry.settledAt = this.now();
      });
    this.inFlight.set(key, entry);
    return entry.result;
  }

  size(): number {
    return this.inFlight.size;
  }

  /** Bounded by time (ADR-035): at most one sweep per second, never one per call. */
  private evict(): void {
    const now = this.now();
    if (now - this.lastEviction < 1_000) {
      return;
    }
    this.lastEviction = now;
    for (const [key, entry] of this.inFlight) {
      if (entry.settledAt !== null && now - entry.settledAt > this.shareMs) {
        this.inFlight.delete(key);
      }
    }
  }
}

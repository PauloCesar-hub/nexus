/**
 * Delivery is at least once (ADR-031): the same eventId can arrive twice, e.g. after a
 * reconnect. A bounded memory of recent ids drops duplicates.
 */
export class SeenEvents {
  private readonly ids = new Set<string>();

  constructor(private readonly max = 500) {}

  /** True the first time an id is seen. */
  firstTime(id: string): boolean {
    if (this.ids.has(id)) return false;
    this.ids.add(id);
    if (this.ids.size > this.max) {
      this.ids.delete(this.ids.values().next().value as string);   // oldest first
    }
    return true;
  }
}

export type LiveActivity = { eventId: string; type: string; issueId: string };

export function parseActivity(data: string): LiveActivity | null {
  try {
    const v = JSON.parse(data);
    return v && typeof v.eventId === "string" && typeof v.issueId === "string" && typeof v.type === "string" ? v : null;
  } catch {
    return null;
  }
}

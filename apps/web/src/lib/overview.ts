import { STATUSES } from "./issues";

export type StatusBar = { status: string; count: number; width: number; share: number };

/**
 * One bar per status, in workflow order. `width` is relative to the LARGEST count (the axis starts
 * at 0), `share` to the total. Both are whole percentages. A count above 0 always has a visible bar.
 */
export function statusBars(counts: Record<string, number> | undefined): StatusBar[] {
  const values = STATUSES.map((status) => counts?.[status] ?? 0);
  const max = Math.max(...values);
  const total = values.reduce((sum, count) => sum + count, 0);
  return STATUSES.map((status, index) => {
    const count = values[index];
    return {
      status,
      count,
      width: count === 0 ? 0 : Math.max(1, Math.round((count / max) * 100)),
      share: count === 0 ? 0 : Math.round((count / total) * 100),
    };
  });
}

/** Every issue that is neither done nor cancelled. */
export function openTotal(counts: Record<string, number> | undefined): number {
  return STATUSES.filter((status) => status !== "DONE" && status !== "CANCELLED")
    .reduce((sum, status) => sum + (counts?.[status] ?? 0), 0);
}

/** A total over part of the projects is only a minimum, and must look like one. */
export function totalText(total: number, complete: boolean): string {
  return new Intl.NumberFormat("en").format(total) + (complete ? "" : "+");
}

const DEPLOYMENT_TONES: Record<string, "good" | "bad"> = {
  SUCCEEDED: "good", FAILED: "bad", ROLLED_BACK: "bad", ROLLBACK_FAILED: "bad",
};

/** Colour only supports the status text next to it. */
export function deploymentTone(status: string | undefined): "good" | "bad" | "neutral" {
  return DEPLOYMENT_TONES[status ?? ""] ?? "neutral";
}

/** "ROLLBACK_FAILED" -> "Rollback failed". */
export function sentence(value: string | undefined): string {
  const text = (value ?? "").toLowerCase().replaceAll("_", " ");
  return text.charAt(0).toUpperCase() + text.slice(1);
}

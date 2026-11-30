/**
 * The audit log's metadata as text: ids, numbers and enum names only (ADR-024). Nested values are
 * shown as JSON, and always rendered as plain text.
 */
export function metadataText(metadata: Record<string, unknown> | undefined): string {
  return Object.entries(metadata ?? {})
    .filter(([, value]) => value !== null && value !== undefined)
    .map(([key, value]) => `${key}: ${typeof value === "object" ? JSON.stringify(value) : String(value)}`)
    .join(" - ");
}

/** "ISSUE_STATUS_CHANGED" or "IssueStatusChanged" -> "Issue status changed". */
export function eventName(type: string | undefined): string {
  const words = (type ?? "").replace(/([a-z0-9])([A-Z])/g, "$1 $2").replace(/[_.]+/g, " ").toLowerCase().trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

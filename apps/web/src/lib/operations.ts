/** Options of the operations forms. The API validates them: these lists only fill the menus. */
export const TIERS = [
  { value: "DEVELOPMENT", label: "Development" },
  { value: "STAGING", label: "Staging" },
  { value: "PRODUCTION", label: "Production" },
];

export const SEVERITIES = [
  { value: "SEV1", label: "SEV1 - most severe" },
  { value: "SEV2", label: "SEV2" },
  { value: "SEV3", label: "SEV3" },
  { value: "SEV4", label: "SEV4 - least severe" },
];

export const COMPARATORS = [
  { value: "GT", label: "greater than (>)" },
  { value: "GTE", label: "at least (>=)" },
  { value: "LT", label: "less than (<)" },
  { value: "LTE", label: "at most (<=)" },
];

const SYMBOLS: Record<string, string> = { GT: ">", GTE: ">=", LT: "<", LTE: "<=" };

export function comparatorSymbol(comparator: string | undefined): string {
  return SYMBOLS[comparator ?? ""] ?? comparator ?? "";
}

/** Groups of final deployment statuses an automation can react to. "" = any of them. */
export const DEPLOYMENT_RESULTS = [
  { value: "FAILED,ROLLED_BACK,ROLLBACK_FAILED", label: "It fails (rolled back or not)" },
  { value: "ROLLBACK_FAILED", label: "Its rollback fails" },
  { value: "SUCCEEDED", label: "It succeeds" },
  { value: "", label: "It ends in any way" },
];

const FINAL = new Set(["SUCCEEDED", "FAILED", "ROLLED_BACK", "ROLLBACK_FAILED", "CANCELLED"]);

export function isFinished(status: string | undefined): boolean {
  return FINAL.has(status ?? "");
}

/** A number typed in a form, or null. An empty field is not 0. */
export function numberFrom(value: FormDataEntryValue | null): number | null {
  if (typeof value !== "string" || !value.trim()) return null;
  const number = Number(value);
  return Number.isFinite(number) ? number : null;
}

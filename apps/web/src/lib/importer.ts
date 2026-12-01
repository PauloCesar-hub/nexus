/**
 * Reads issue files from other platforms, in the browser (ADR-074), and turns them into the one
 * format the API accepts. Everything in a file is untrusted TEXT. Anything left out, shortened or
 * guessed is reported in `notes`, never silently.
 */
export type Source = "GITHUB" | "GITLAB" | "CSV" | "NEXUS";
export type ImportLabel = { name: string; color?: string };
export type ImportItem = {
  externalId: string; title: string; description?: string; status: string; priority: string;
  createdAt?: string; labels: ImportLabel[];
};
export type Ready = { kind: "ready"; source: Source; items: ImportItem[]; notes: string[] };
export type Table = { kind: "table"; headers: string[]; rows: string[][] };
export type Parsed = Ready | Table | { kind: "error"; error: string };

export const EXPORT_FORMAT = "nexus.issues";
/** In a file that is not the whole project: whether it is the first or the last part. */
export type ExportPart = { first: boolean; last: boolean };
/** Ends the name of a file that is not the whole project. */
export const PARTIAL = "-partial";
export const MAX_FILE_BYTES = 20_000_000;
export const MAX_ITEMS = 5_000;
export const MAX_PROJECT_LABELS = 200;
const MAX_TITLE = 255;
const MAX_DESCRIPTION = 10_000;
const MAX_LABELS = 20;
const MAX_LABEL = 100;
const MAX_ID = 300;

const STATUSES: Record<string, string[]> = {
  BACKLOG: ["backlog", "open", "opened", "new", "triage", "reopened"],
  TODO: ["todo", "to do", "unstarted", "ready", "selected for development"],
  IN_PROGRESS: ["in progress", "doing", "started"],
  IN_REVIEW: ["in review", "review", "code review"],
  DONE: ["done", "closed", "complete", "completed", "resolved"],
  CANCELLED: ["cancelled", "canceled", "not planned", "duplicate", "won't do", "won't fix", "wontfix"],
};
const PRIORITIES: Record<string, string[]> = {
  LOW: ["low", "lowest", "minor", "trivial"],
  MEDIUM: ["medium", "normal", "none", "no priority"],
  HIGH: ["high", "major"],
  CRITICAL: ["critical", "highest", "urgent", "blocker"],
};

const fail = (error: string): { kind: "error"; error: string } => ({ kind: "error", error });

/** UTF-8, or the UTF-16 that Windows PowerShell writes with ">". Null = another encoding. */
export function decodeFile(bytes: Uint8Array): string | null {
  const encoding = bytes[0] === 0xff && bytes[1] === 0xfe ? "utf-16le"
    : bytes[0] === 0xfe && bytes[1] === 0xff ? "utf-16be" : "utf-8";
  try {
    return new TextDecoder(encoding, { fatal: true }).decode(bytes);   // also drops the byte order mark
  } catch {
    return null;
  }
}

/** The format is recognized from the content, never from the file's name. */
export function parseFile(text: string): Parsed {
  const start = text.trimStart()[0];
  if (start === undefined) return fail("This file is empty.");
  if (start !== "[" && start !== "{") return parseTable(text);
  let data: unknown;
  try {
    data = JSON.parse(text);
  } catch {
    return fail("This JSON file is incomplete or damaged. Create it again.");
  }
  if (Array.isArray(data)) {
    const first = data[0];
    if (data.length === 0) return fail("This file has no issues.");
    if (isObject(first) && "web_url" in first && "iid" in first) return ready("GITLAB", data, fromGitLab);
    if (isObject(first) && "url" in first && "number" in first) return ready("GITHUB", data, fromGitHub);
  } else if (isObject(data) && data.format === EXPORT_FORMAT) {
    if (data.version !== 1 || !Array.isArray(data.issues)) return fail("This export needs a newer version of Nexus.");
    const parsed = ready("NEXUS", data.issues, fromNexus);
    // Anything there, even damaged, means it may not be the whole project: never say nothing.
    if (parsed.kind === "ready" && data.part !== undefined) {
      parsed.notes.unshift(isObject(data.part) && data.part.last === true
        ? "This file is only the last part of an export. Import the other parts too."
        : "This file is only part of an export: the project has more issues. Import every part, up to the last one.");
    }
    return parsed;
  }
  return fail("This JSON file is not in a format Nexus knows. Follow the steps for your platform.");
}

type Raw = {
  id?: unknown; title?: unknown; description?: unknown; status?: unknown; priority?: unknown; createdAt?: unknown;
  labels?: ImportLabel[]; link?: string;
};

function fromGitHub(issue: Record<string, unknown>): Raw {
  const state = text(issue.state).toLowerCase();
  const reason = text(issue.stateReason).toLowerCase().replaceAll("_", " ");
  return {
    id: issue.url, title: issue.title, description: issue.body, createdAt: issue.createdAt, link: text(issue.url),
    status: state === "closed" && (reason === "not planned" || reason === "duplicate") ? reason : state,
    labels: list(issue.labels).filter(isObject).map((label) => ({ name: text(label.name), color: hexColor(label.color) })),
  };
}

function fromGitLab(issue: Record<string, unknown>): Raw {
  return {
    id: gitLabId(text(issue.web_url)), title: issue.title, description: issue.description, status: issue.state,
    createdAt: issue.created_at, link: text(issue.web_url),
    labels: list(issue.labels).map((label) => ({ name: text(isObject(label) ? label.name : label) })),
  };
}

function fromNexus(issue: Record<string, unknown>): Raw {
  return {
    id: issue.id, title: issue.title, description: issue.description, createdAt: issue.createdAt,
    status: text(issue.status).replaceAll("_", " "), priority: issue.priority,
    labels: list(issue.labels).filter(isObject).map((label) => ({ name: text(label.name), color: hexColor(label.color) })),
  };
}

/** GitLab shows the same issue as /-/issues/1 and /-/work_items/1: both are one id. */
function gitLabId(url: string): string {
  return url.replace(/\/-\/work_items\/(\d+)$/, "/-/issues/$1");
}

function ready(source: Source, rows: unknown[], read: (row: Record<string, unknown>) => Raw): Parsed {
  return build(source, rows.map((row) => (isObject(row) ? read(row) : {})));
}

/** Applies the API's limits to every issue, and counts everything that had to change. */
function build(source: Source, rows: Raw[]): Ready | { kind: "error"; error: string } {
  if (rows.length > MAX_ITEMS) {
    return fail(`This file has ${rows.length} issues. The limit is ${MAX_ITEMS} per file: split it into smaller files.`);
  }
  const counts = new Map<string, number>();
  const count = (what: string) => counts.set(what, (counts.get(what) ?? 0) + 1);
  const unknown = { status: new Set<string>(), priority: new Set<string>() };
  const items = new Map<string, ImportItem>();
  for (const row of rows) {
    const externalId = text(row.id).trim();
    const fullTitle = clean(text(row.title)).trim();
    if (!externalId || externalId.length > MAX_ID || externalId !== clean(externalId) || /\p{Cc}/u.test(externalId)
      || (source === "NEXUS" && !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(externalId))) {
      count("left out: no usable ID");
      continue;
    }
    if (!/[^\s\p{Cc}]/u.test(fullTitle)) {
      count("left out: no title");
      continue;
    }
    if (items.has(externalId)) {
      count("left out: the same ID appears earlier in the file");
      continue;
    }
    let body = clean(text(row.description));
    let title = fullTitle;
    if (fullTitle.length > MAX_TITLE) {
      title = `${cut(fullTitle, MAX_TITLE - 3)}...`;
      body = `${fullTitle}\n\n${body}`;
      count("with a shortened title (the full one is at the top of the description)");
    }
    const footer = row.link ? `\n\nImported from ${row.link}` : "";
    if (body.length + footer.length > MAX_DESCRIPTION) {
      const notice = `\n\n[Shortened during the import. The original has ${body.length} characters.]`;
      body = cut(body, MAX_DESCRIPTION - footer.length - notice.length) + notice;
      count(`with a description shortened to 10,000 characters`);
    }
    const createdAt = isoDate(text(row.createdAt));
    if (!createdAt) count("with no date Nexus can read (the import date is used)");
    const description = (body + footer).trim() ? body + footer : undefined;
    items.set(externalId, {
      externalId, title, description, createdAt,
      status: match(STATUSES, text(row.status), "BACKLOG", unknown.status),
      priority: match(PRIORITIES, text(row.priority), "MEDIUM", unknown.priority),
      labels: labelsOf(row.labels ?? [], count),
    });
  }
  if (items.size === 0) return fail("No issue in this file has both an ID and a title.");
  const notes = [...counts].map(([what, n]) => `${n} ${n === 1 ? "issue" : "issues"} ${what}.`);
  if (unknown.status.size > 0) notes.push(`Status not recognized, so Backlog is used: ${some(unknown.status)}.`);
  if (unknown.priority.size > 0) notes.push(`Priority not recognized, so Medium is used: ${some(unknown.priority)}.`);
  return { kind: "ready", source, items: [...items.values()], notes };
}

function labelsOf(labels: ImportLabel[], count: (what: string) => void): ImportLabel[] {
  const kept = new Map<string, ImportLabel>();
  let dropped = false;
  for (const label of labels) {
    const name = clean(label.name).trim();
    if (!/[^\s\p{Cc}]/u.test(name) || kept.has(name.toLowerCase())) continue;
    if (name.length > MAX_LABEL || kept.size === MAX_LABELS) dropped = true;
    else kept.set(name.toLowerCase(), label.color ? { name, color: label.color } : { name });
  }
  if (dropped) count(`with labels left out (at most ${MAX_LABELS} per issue, ${MAX_LABEL} characters each)`);
  return [...kept.values()];
}

// --- CSV

export const CSV_FIELDS = [
  { field: "title", label: "Title", required: true, names: ["title", "summary", "card name", "name"] },
  { field: "id", label: "ID", required: true, names: ["issue key", "url", "card url", "id", "issue id", "card id", "key"] },
  { field: "description", label: "Description", required: false, names: ["description", "card description", "body"] },
  { field: "status", label: "Status", required: false, names: ["status", "state", "list name"] },
  { field: "priority", label: "Priority", required: false, names: ["priority"] },
  { field: "labels", label: "Labels", required: false, names: ["labels", "label", "tags"] },
  { field: "createdAt", label: "Created on", required: false, names: ["created", "created at (utc)", "created at", "createdat"] },
] as const;

export type CsvField = (typeof CSV_FIELDS)[number]["field"];
export type Mapping = Record<CsvField, number | null>;

/** A CSV file with a header row, separated by commas, semicolons or tabs. */
function parseTable(text: string): Parsed {
  const firstLine = text.slice(0, text.search(/[\r\n]|$/));
  const unquoted = firstLine.replace(/"[^"]*"/g, "");
  const separator = [",", ";", "\t"].map((s) => ({ s, n: unquoted.split(s).length }))
    .reduce((best, next) => (next.n > best.n ? next : best)).s;
  const rows: string[][] = [];
  let row: string[] = [];
  let start = 0;
  let parts: string[] = [];
  let quoted = false;
  let closed = false;
  const endCell = (end: number) => {
    row.push(parts.join("") + text.slice(start, end));
    parts = [];
    closed = false;
  };
  const endRow = () => {
    if (row.some((cell) => cell.trim())) rows.push(row);
    row = [];
  };
  for (let i = 0; i < text.length; i++) {
    const char = text[i];
    if (quoted) {
      if (char !== '"') continue;
      parts.push(text.slice(start, i));
      if (text[i + 1] === '"') {
        parts.push('"');
        start = ++i + 1;
      } else {
        quoted = false;
        closed = true;
        start = i + 1;
      }
    } else if (char === '"' && i === start && !closed) {
      quoted = true;
      start++;
    } else if (char === separator || char === "\n" || char === "\r") {
      endCell(i);
      if (char !== separator) {
        endRow();
        if (rows.length > MAX_ITEMS + 1) return fail(`The limit is ${MAX_ITEMS} rows per file: split it into smaller files.`);
        if (char === "\r" && text[i + 1] === "\n") i++;
      }
      start = i + 1;
    }
  }
  if (quoted) return fail("This CSV file is incomplete: a quotation mark is never closed. Create it again.");
  endCell(text.length);
  endRow();
  const [headers, ...data] = rows;
  if (!headers || headers.length < 2 || data.length === 0) {
    return fail("This is not a CSV file with a header row, at least two columns and one issue.");
  }
  if (data.length > MAX_ITEMS) {
    return fail(`This file has ${data.length} rows. The limit is ${MAX_ITEMS} per file: split it into smaller files.`);
  }
  return { kind: "table", headers: headers.map((header) => header.trim()), rows: data };
}

export function isGitLabCsv(table: Table): boolean {
  return ["Issue ID", "URL", "State", "Created At (UTC)"].every((header) => table.headers.includes(header));
}

/** The best guess for each column, for the person to check. */
export function guessMapping(table: Table): Mapping {
  const used = new Set<number>();
  const pick = (names: readonly string[]) => {
    for (const name of names) {
      const index = table.headers.findIndex((header, i) => header.toLowerCase() === name && !used.has(i));
      if (index >= 0) {
        used.add(index);
        return index;
      }
    }
    return null;
  };
  return Object.fromEntries(CSV_FIELDS.map(({ field, names }) => [field, pick(names)])) as Mapping;
}

/**
 * `origin` is part of the id ("jira:WEB-1"): two tools can use the same ids, and without it the
 * second file's issues would look already imported. GitLab's ids are addresses, unique already.
 */
export function fromTable(table: Table, mapping: Mapping, origin: string): Ready | { kind: "error"; error: string } {
  if (mapping.title === null || mapping.id === null || mapping.title === mapping.id) return fail("Choose the title and ID columns.");
  const gitLab = isGitLabCsv(table) && table.headers[mapping.id] === "URL";
  const name = origin.trim().toLowerCase();
  if (!gitLab && !/^[a-z0-9][a-z0-9 ._-]{0,39}$/.test(name)) {
    return fail("Name where the file comes from, with letters and numbers, such as jira.");
  }
  // Jira repeats the "Labels" column, once per label.
  const labelColumns = table.headers.flatMap((header, i) => (mapping.labels !== null && header === table.headers[mapping.labels] ? [i] : []));
  const result = build(gitLab ? "GITLAB" : "CSV", table.rows.map((row) => {
    const cell = (field: CsvField) => row[mapping[field] ?? -1] ?? "";
    const id = cell("id").trim();
    return {
      id: gitLab ? gitLabId(id) : id && `${name}:${id}`, title: cell("title"), description: cell("description"),
      status: cell("status"), priority: cell("priority"), createdAt: cell("createdAt"),
      link: gitLab ? id : undefined,
      labels: labelColumns.flatMap((i) => (row[i] ?? "").split(",").map((label) => ({ name: label }))),
    };
  }));
  const wide = table.rows.filter((row) => row.length > table.headers.length).length;
  if (result.kind === "ready" && wide > 0) {
    result.notes.push(`${wide} ${wide === 1 ? "row has" : "rows have"} more columns than the header. Check the issues below.`);
  }
  return result;
}

// --- batches

/** At most 100 issues and `maxBytes` of JSON each. One issue is always far smaller than a batch. */
export function batches(items: ImportItem[], maxBytes = 800_000): ImportItem[][] {
  const encoder = new TextEncoder();
  const result: ImportItem[][] = [];
  let size = 0;
  for (const item of items) {
    const bytes = encoder.encode(JSON.stringify(item)).length + 1;
    if (result.length === 0 || result[result.length - 1].length === 100 || size + bytes > maxBytes) {
      result.push([]);
      size = 0;
    }
    result[result.length - 1].push(item);
    size += bytes;
  }
  return result;
}

/** Each new label once, although every batch reports its own. */
export function uniqueLabels(names: string[]): string[] {
  return [...new Map(names.map((name) => [name.toLowerCase(), name] as const).reverse()).values()].reverse();
}

// --- values

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function list(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function text(value: unknown): string {
  return typeof value === "string" ? value : typeof value === "number" ? String(value) : "";
}

/** Without what PostgreSQL cannot store: NUL, and half of a surrogate pair. */
function clean(value: string): string {
  return value.replaceAll("\0", "").replace(/\p{Cs}/gu, "\ufffd");
}

/** Never cuts a character (surrogate pair) in half. */
function cut(value: string, max: number): string {
  const end = /[\ud800-\udbff]/.test(value[max - 1] ?? "") ? max - 1 : max;
  return value.slice(0, end);
}

function some(values: Set<string>): string {
  const shown = [...values].slice(0, 5).map((value) => `"${cut(value, 40)}"`).join(", ");
  return values.size > 5 ? `${shown} and ${values.size - 5} more` : shown;
}

function match(known: Record<string, string[]>, raw: string, fallback: string, unknown: Set<string>): string {
  const value = raw.trim().toLowerCase().replaceAll("\u2019", "'");
  if (!value) return fallback;
  const found = Object.keys(known).find((key) => known[key].includes(value));
  if (!found) unknown.add(raw.trim());
  return found ?? fallback;
}

function hexColor(value: unknown): string | undefined {
  const color = text(value).replace(/^#/, "");
  return /^[0-9a-fA-F]{6}$/.test(color) ? `#${color}` : undefined;
}

/**
 * Only dates that can be read one way: 2024-03-04, with or without a time (UTC when it has no
 * zone). 03/04/2024 is April in one country and March in another, so it is not guessed.
 */
export function isoDate(raw: string, now = Date.now()): string | undefined {
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}:\d{2})(?::(\d{2}(?:\.\d+)?))?)?\s*(Z|UTC|[+-]\d{2}:?\d{2})?$/.exec(raw.trim());
  if (!m) return undefined;
  const [, year, month, day, time = "00:00", seconds = "00", zone = "Z"] = m;
  // Date.parse turns February 30 into March 1: a date that does not exist is not a date.
  if (Number(day) > new Date(Date.UTC(Number(year), Number(month), 0)).getUTCDate()) return undefined;
  const offset = zone === "UTC" ? "Z" : zone.replace(/^([+-]\d{2})(\d{2})$/, "$1:$2");
  const millis = Date.parse(`${year}-${month}-${day}T${time}:${seconds}${offset}`);
  return Number.isNaN(millis) || millis < 0 || millis > now ? undefined : new Date(millis).toISOString();
}

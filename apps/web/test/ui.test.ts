import { describe, expect, it } from "vitest";
import { mergeComments, type Comment } from "../src/lib/comments";
import { hueOf, initials, relativeTime, safeColor } from "../src/lib/format";
import { filterQuery, isOutdated, issueStamp, parseFilters, statusesFor } from "../src/lib/issues";

describe("relative time", () => {
  const now = Date.parse("2026-11-30T12:00:00Z");
  it.each([
    ["2026-11-30T12:05:00Z", "just now"],   // clock skew
    ["2026-11-30T11:59:01Z", "just now"],
    ["2026-11-30T11:59:00Z", "1 minute ago"],
    ["2026-11-30T11:00:00Z", "1 hour ago"],
    ["2026-11-29T12:00:00Z", "yesterday"],
    ["2026-09-30T12:00:00Z", "2 months ago"],
    ["2024-11-29T12:00:00Z", "2 years ago"],
    ["not a date", ""],
    [undefined, ""],
  ])("%s -> %s", (iso, text) => expect(relativeTime(iso, now)).toBe(text));
});

describe("names and colours", () => {
  it("takes initials by character, never half of one", () => {
    expect(initials("  ana maria  souza ")).toBe("AS");
    expect(initials("élodie")).toBe("É");
    expect(initials("\u{1F600} x")).toBe("\u{1F600}X");
    expect(initials("   ")).toBe("?");
  });

  it("gives one text the same hue every time", () => {
    expect(hueOf("a")).toBe(hueOf("a"));
    expect(hueOf("a")).not.toBe(hueOf("b"));
    expect(hueOf("x".repeat(500))).toBeLessThan(360);
  });

  it("lets only #RRGGBB into a style", () => {
    expect(safeColor("#A1b2C3")).toBe("#A1b2C3");
    for (const color of [undefined, "", "red", "#fff", "#A1B2C3;", "url(https://x.test)", "#A1B2C3\n"]) {
      expect(safeColor(color)).toBeNull();
    }
  });
});

describe("issue filters", () => {
  it("defaults to open issues, newest first, with a clean URL", () => {
    const filters = parseFilters({});
    expect(filters).toEqual({ view: "open", status: undefined, priority: undefined, sort: "-createdAt", q: undefined });
    expect(statusesFor(filters)).toEqual(["BACKLOG", "TODO", "IN_PROGRESS", "IN_REVIEW"]);
    expect(filterQuery(filters)).toBe("?");
  });

  it("maps the tabs, and lets one status win over them", () => {
    expect(statusesFor(parseFilters({ view: "closed" }))).toEqual(["DONE", "CANCELLED"]);
    expect(statusesFor(parseFilters({ view: "all" }))).toBeUndefined();
    expect(statusesFor(parseFilters({ view: "open", status: "DONE" }))).toEqual(["DONE"]);
  });

  it("ignores unknown or repeated values", () => {
    expect(parseFilters({ view: "x", status: "done", priority: ["LOW", "HIGH"], sort: "title", q: "  " })).toEqual(parseFilters({}));
    expect(parseFilters({ q: "a".repeat(500) }).q).toHaveLength(200);
  });

  it("survives a round trip through the URL", () => {
    const filters = parseFilters({ view: "all", status: "TODO", priority: "HIGH", sort: "updatedAt", q: "a&b=c #1" });
    expect(parseFilters(Object.fromEntries(new URLSearchParams(filterQuery(filters))))).toEqual(filters);
    expect(new URLSearchParams(filterQuery(filters, "next")).get("cursor")).toBe("next");
  });
});

describe("is the issue on screen out of date?", () => {
  const red = { id: "1", name: "bug", color: "#FF0000" }, blue = { id: "2", name: "ui", color: "#0000FF" };
  const v1 = issueStamp({ version: 1 }), v2 = issueStamp({ version: 2 });

  it("does not depend on the order of the labels", () => {
    expect(issueStamp({ version: 1, labels: [red, blue] })).toBe(issueStamp({ version: 1, labels: [blue, red] }));
  });

  it("announces a newer version, never the page's own or an older one", () => {
    expect(isOutdated(v1, null)).toBe(false);
    expect(isOutdated(v1, { shown: v1, now: v2 })).toBe(true);
    expect(isOutdated(v2, { shown: v1, now: v2 })).toBe(false);   // the caller's own save
    expect(isOutdated(v2, { shown: v1, now: v1 })).toBe(false);   // a late read
  });

  it("announces changed labels, until the page has been rendered again", () => {
    const labelled = issueStamp({ version: 1, labels: [red] });
    expect(isOutdated(v1, { shown: v1, now: labelled })).toBe(true);
    expect(isOutdated(issueStamp({ version: 1, labels: [red, blue] }), { shown: v1, now: labelled })).toBe(false);
  });

  it("assumes a change when the issue cannot be read", () => {
    expect(isOutdated(v1, { shown: v1, now: null })).toBe(true);
    expect(isOutdated(v2, { shown: v1, now: null })).toBe(false);
  });
});

describe("merging comments", () => {
  const comment = (id: string, minute: number, body = id): Comment =>
    ({ id, body, authorName: "A", createdAt: `2026-11-30T12:0${minute}:00Z` });

  it("keeps one of each, oldest first, preferring the newer copy", () => {
    const merged = mergeComments([comment("b", 2), comment("c", 3)], [comment("a", 1), comment("b", 2, "edited")]);
    expect(merged.map((c) => c.id)).toEqual(["a", "b", "c"]);
    expect(merged[1].body).toBe("edited");
  });
});

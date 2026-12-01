import { describe, expect, it } from "vitest";
import {
  batches, decodeFile, fromTable, guessMapping, isGitLabCsv, isoDate, parseFile, uniqueLabels, type Parsed, type Ready,
  type Table,
} from "@/lib/importer";
import { cloneCommands, githubName } from "@/lib/repository";

function ready(parsed: Parsed): Ready {
  expect(parsed).toMatchObject({ kind: "ready" });
  return parsed as Ready;
}
function table(text: string): Table {
  const parsed = parseFile(text);
  expect(parsed).toMatchObject({ kind: "table" });
  return parsed as Table;
}
const gitHub = (extra: object) => JSON.stringify([{
  number: 1, title: "T", body: "B", state: "OPEN", stateReason: "", labels: [],
  createdAt: "2026-12-01T07:10:51Z", url: "https://github.com/o/r/issues/1", ...extra,
}]);

describe("GitHub, as `gh issue list --json` writes it", () => {
  it("keeps the text, label colours, date and a link back", () => {
    const { source, items, notes } = ready(parseFile(gitHub({
      body: "<img src=x onerror=alert(1)>", labels: [{ id: "x", name: "bug", description: "d", color: "c62946" }],
    })));
    expect(source).toBe("GITHUB");
    expect(notes).toEqual([]);
    expect(items).toEqual([{
      externalId: "https://github.com/o/r/issues/1", title: "T", status: "BACKLOG", priority: "MEDIUM",
      description: "<img src=x onerror=alert(1)>\n\nImported from https://github.com/o/r/issues/1",
      createdAt: "2026-12-01T07:10:51.000Z", labels: [{ name: "bug", color: "#c62946" }],
    }]);
  });
  it.each([
    ["OPEN", "REOPENED", "BACKLOG"], ["CLOSED", "COMPLETED", "DONE"], ["CLOSED", "NOT_PLANNED", "CANCELLED"],
    ["CLOSED", "DUPLICATE", "CANCELLED"], ["CLOSED", null, "DONE"],
  ])("%s/%s becomes %s", (state, stateReason, status) => {
    expect(ready(parseFile(gitHub({ state, stateReason }))).items[0].status).toBe(status);
  });
});

describe("GitLab", () => {
  it("gives both forms of an issue's address the same id", () => {
    const issue = { iid: 8, title: "T", description: null, state: "opened", labels: ["a::b"], created_at: "2026-12-01T06:06:55.256Z" };
    const ids = ["work_items", "issues"].map((kind) =>
      ready(parseFile(JSON.stringify([{ ...issue, web_url: `https://gitlab.com/g/p/-/${kind}/8` }]))).items[0]);
    expect(ids.map((item) => item.externalId)).toEqual(Array(2).fill("https://gitlab.com/g/p/-/issues/8"));
    expect(ids[0]).toMatchObject({ status: "BACKLOG", labels: [{ name: "a::b" }] });

    const csv = table("Title,Description,Issue ID,URL,State,Created At (UTC),Labels\n"
      + 'T,"a\nb",8,https://gitlab.com/g/p/-/work_items/8,Closed,2026-01-02 03:04:05,"x,y"\n');
    expect(isGitLabCsv(csv)).toBe(true);
    const parsed = ready(fromTable(csv, guessMapping(csv), ""));
    expect(parsed.source).toBe("GITLAB");
    expect(parsed.items[0]).toMatchObject({
      externalId: "https://gitlab.com/g/p/-/issues/8", status: "DONE", createdAt: "2026-01-02T03:04:05.000Z",
      labels: [{ name: "x" }, { name: "y" }],
    });
  });
});

describe("CSV", () => {
  it("reads quotes, line breaks, CRLF and the three separators", () => {
    expect(table('ID,Title\r\n1,"a ""b"", c\r\nd"\r\n\r\n2,e').rows).toEqual([["1", 'a "b", c\r\nd'], ["2", "e"]]);
    expect(table('ID;"Title, long"\n1;a,b').headers).toEqual(["ID", "Title, long"]);
    expect(table("ID\tTitle\n1\ta;b").rows).toEqual([["1", "a;b"]]);
  });
  it("guesses Jira's columns, and reads its repeated Labels column", () => {
    const jira = table("Summary,Issue key,Issue id,Status,Priority,Created,Labels,Labels\n"
      + "T,WEB-1,10001,In Progress,Highest,03/Apr/24 1:00 PM,a,b\n");
    const mapping = guessMapping(jira);
    expect(mapping).toEqual({
      title: 0, id: 1, description: null, status: 3, priority: 4, labels: 6,
      createdAt: 5,
    });
    const { items, notes } = ready(fromTable(jira, mapping, " Jira "));
    expect(items[0]).toEqual({
      externalId: "jira:WEB-1", title: "T", status: "IN_PROGRESS", priority: "CRITICAL",
      labels: [{ name: "a" }, { name: "b" }], createdAt: undefined, description: undefined,
    });
    expect(notes).toEqual(["1 issue with no date Nexus can read (the import date is used)."]);
  });
  it("uses the selected position for duplicate headers", () => {
    const csv = table("ID,Title,Description,Description\n1,A,old,new");
    const mapping = { ...guessMapping(csv), description: 3 };
    expect(ready(fromTable(csv, mapping, "x")).items[0].description).toBe("new");
  });
  it("needs a title, an ID and a name for where the file comes from", () => {
    const csv = table("ID,Title\n1,A");
    const mapping = guessMapping(csv);
    expect(fromTable(csv, { ...mapping, id: null }, "x")).toMatchObject({ kind: "error" });
    expect(fromTable(csv, mapping, " ")).toMatchObject({ kind: "error" });
    expect(ready(fromTable(csv, mapping, "a")).items[0].externalId)
      .not.toBe(ready(fromTable(csv, mapping, "b")).items[0].externalId);
  });
  it("reports unknown values, missing fields, repeated ids and wide rows", () => {
    const csv = table("ID,Title,Status,Priority\n1,A,Someday,P9\n1,B,,\n,C,,\n4,,,\n5,E,,,extra");
    const { items, notes } = ready(fromTable(csv, guessMapping(csv), "x"));
    expect(items.map((item) => item.externalId)).toEqual(["x:1", "x:5"]);
    expect(items[0]).toMatchObject({ status: "BACKLOG", priority: "MEDIUM" });
    const all = notes.join(" ");
    for (const part of ["same ID", "no usable ID", "no title", '"Someday"', '"P9"', "1 row has more columns"]) {
      expect(all).toContain(part);
    }
  });
});

describe("a Nexus export", () => {
  const issue = {
    id: "0b6f7a3e-1111-4222-8333-444455556666", key: "A-1", title: "T", description: "  as is\n", status: "IN_REVIEW",
    priority: "HIGH", createdAt: "2020-01-02T03:04:05.123456Z", labels: [{ name: "Bug", color: "#AA0000" }],
  };
  const file = (extra: object, version = 1) =>
    JSON.stringify({ format: "nexus.issues", version, issues: [{ ...issue, ...extra }] });

  it("comes back as it was", () => {
    expect(ready(parseFile(file({}))).items).toEqual([{
      externalId: issue.id, title: "T", description: "  as is\n", status: "IN_REVIEW", priority: "HIGH",
      createdAt: "2020-01-02T03:04:05.123Z", labels: [{ name: "Bug", color: "#AA0000" }],
    }]);
  });
  it.each(["BACKLOG", "TODO", "IN_PROGRESS", "IN_REVIEW", "DONE", "CANCELLED"])("keeps the status %s", (status) => {
    expect(ready(parseFile(file({ status })))).toMatchObject({ notes: [], items: [{ status }] });
  });
  it("refuses a newer version, an incomplete file and ids that are not issue ids", () => {
    expect(parseFile(file({}, 2))).toMatchObject({ kind: "error" });
    expect(parseFile(file({}).slice(0, -2))).toMatchObject({ kind: "error" });
    expect(parseFile(file({ id: "1" }))).toMatchObject({ kind: "error" });
  });
});

describe("limits and odd files", () => {
  it("shortens long text without cutting a character, and says so", () => {
    const { items: [item], notes } = ready(parseFile(gitHub({ title: "x".repeat(251) + "🚀".repeat(9), body: "y🚀".repeat(9000) })));
    expect(item.title).toBe(`${"x".repeat(251)}...`);
    expect(item.description!.length).toBeLessThanOrEqual(10_000);
    expect(item.description!.length).toBeGreaterThan(9_990);
    expect(item.description).toMatch(/^x+(🚀){9}\n\n/u);
    expect(item.description).toMatch(/Imported from https:\/\/github\.com\/o\/r\/issues\/1$/);
    expect(item.description).not.toMatch(/\p{Cs}/u);
    expect(notes).toHaveLength(2);
  });
  it("removes what the database cannot store", () => {
    const { items: [item] } = ready(parseFile(gitHub({ title: "a\0b\ud83d", body: "c\0" })));
    expect(item.title).toBe("ab�");
    expect(item.description).toMatch(/^c\n/);
    expect(parseFile(gitHub({ url: "https://x/\n1" }))).toMatchObject({ kind: "error" });
    expect(parseFile(gitHub({ url: "u".repeat(301) }))).toMatchObject({ kind: "error" });
    expect(parseFile(gitHub({ title: " \u001c " }))).toMatchObject({ kind: "error" });
  });
  it("keeps at most 20 different labels, and only real colours", () => {
    const labels = [{ name: "Bug", color: "red;x" }, { name: "bug" }, { name: "n".repeat(101) },
      ...Array.from({ length: 30 }, (_, i) => ({ name: `l${i}` }))];
    const { items: [item], notes } = ready(parseFile(gitHub({ labels })));
    expect(item.labels).toHaveLength(20);
    expect(item.labels[0]).toEqual({ name: "Bug" });
    expect(notes.join()).toContain("labels left out");
  });
  it.each(["", "  ", "[]", "{}", "[1]", "null", '{"cards":[]}', '[{"number":1', "just text", "a,b", 'a,b\n"1,2'])(
    "explains why it cannot use %j", (text) => {
      const parsed = parseFile(text);
      expect(parsed.kind).toBe("error");
    });
  it("refuses more than 5,000 issues instead of importing only some", () => {
    const row = JSON.parse(gitHub({}))[0];
    expect(parseFile(JSON.stringify(Array(5001).fill(row)))).toMatchObject({ kind: "error" });
    expect(parseFile("ID,Title\n" + "1,a\n".repeat(5001))).toMatchObject({ kind: "error" });
  });
  it("survives values of the wrong type", () => {
    const { items: [item] } = ready(parseFile(gitHub({ body: { a: 1 }, labels: [null, 1, { name: {} }], state: [], createdAt: 5 })));
    expect(item).toMatchObject({ status: "BACKLOG", labels: [], createdAt: undefined });
  });
  it("reads UTF-8 and PowerShell's UTF-16, and refuses other encodings", () => {
    expect(decodeFile(new TextEncoder().encode("﻿ação"))).toBe("ação");
    expect(decodeFile(new Uint8Array([0xff, 0xfe, ...Buffer.from("ação", "utf16le")]))).toBe("ação");
    expect(decodeFile(new Uint8Array(Buffer.from("ação", "latin1")))).toBeNull();
  });
});

describe("dates", () => {
  it.each([
    ["2024-03-04", "2024-03-04T00:00:00.000Z"], ["2024-03-04 05:06", "2024-03-04T05:06:00.000Z"],
    ["2024-03-04T05:06:07-0300", "2024-03-04T08:06:07.000Z"], ["2024-02-29 01:02:03 UTC", "2024-02-29T01:02:03.000Z"],
  ])("%s", (raw, expected) => expect(isoDate(raw)).toBe(expected));
  it.each(["03/04/2024", "2024-02-30", "2023-02-29", "2024-13-01", "1969-12-31", "2999-01-01", "2024-01-01T25:00", "soon", ""])(
    "does not guess %j", (raw) => expect(isoDate(raw)).toBeUndefined());
});

describe("batches", () => {
  const item = (title: string) => ({ externalId: title, title, status: "BACKLOG", priority: "LOW", labels: [] });

  it("loses nothing, keeps the order, and respects both limits", () => {
    const many = Array.from({ length: 250 }, (_, i) => item(`t${i}`));
    expect(batches(many).map((batch) => batch.length)).toEqual([100, 100, 50]);
    expect(batches(many).flat()).toEqual(many);
    const large = Array.from({ length: 50 }, (_, i) => ({ ...item(`t${i}`), description: "\u0001".repeat(10_000) }));
    const split = batches(large);
    expect(split.flat()).toEqual(large);
    for (const batch of split) expect(Buffer.byteLength(JSON.stringify(batch))).toBeLessThan(810_000);
    expect(batches([])).toEqual([]);
  });
  it("counts a new label once, whatever its case", () => {
    expect(uniqueLabels(["Bug", "ui", "bug", "UI", "x"])).toEqual(["Bug", "ui", "x"]);
  });
});

describe("clone commands", () => {
  it("offers HTTPS, SSH and, only on GitHub, the GitHub CLI", () => {
    expect(cloneCommands("https://github.com/owner/.github")).toEqual({
      url: "https://github.com/owner/.github", https: "git clone https://github.com/owner/.github.git",
      ssh: "git clone git@github.com:owner/.github.git", cli: "gh repo clone owner/.github",
    });
    expect(cloneCommands("https://gitlab.example.com/group/sub/name")).toMatchObject({
      ssh: "git clone git@gitlab.example.com:group/sub/name.git", cli: null,
    });
    expect(cloneCommands("https://github.com/a/b/c")!.cli).toBeNull();
    expect(githubName("https://github.com/owner/name")).toBe("owner/name");
    expect(githubName("https://gitlab.com/owner/name")).toBeNull();
  });
  it.each([
    null, undefined, "", "javascript:alert(1)", "http://github.com/a/b", "https://github.com/a/b;id", "https://github.com/a/$(id)",
    "https://github.com/a/b\nid", "https://github.com/a/b\n", "https://github.com/a/-b", "https://-x.com/a/b", "https://t@github.com/a/b",
    "https://github.com/a/..", "https://github.com/a", `https://github.com/a/${"b".repeat(300)}`,
  ])("shows no command for %j, whatever the API sends", (url) => expect(cloneCommands(url)).toBeNull());
});

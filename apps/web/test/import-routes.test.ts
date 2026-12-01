import { beforeEach, describe, expect, it, vi } from "vitest";
import { POST } from "../src/app/projects/[id]/import/batch/route";
import { GET } from "../src/app/projects/[id]/export/route";
import { parseFile } from "../src/lib/importer";

const { api, jar } = vi.hoisted(() => ({ api: { GET: vi.fn(), POST: vi.fn() }, jar: { get: vi.fn() } }));
vi.mock("server-only", () => ({}));
vi.mock("@/server/api", () => ({ nexusApi: () => api }));
vi.mock("@/server/session", () => ({ ACCESS_COOKIE: "nx_at", requestClientIp: () => Promise.resolve(null) }));
vi.mock("next/headers", () => ({ cookies: () => Promise.resolve(jar) }));

const PROJECT = "11111111-1111-4111-8111-111111111111";

beforeEach(() => {
  [api.GET, api.POST, jar.get].forEach((mock) => mock.mockReset());
  jar.get.mockReturnValue({ value: "token" });
});

describe("an import batch", () => {
  const valid = { source: "CSV", dryRun: true, items: [{ externalId: "1", title: "T" }] };

  function send(body: unknown, headers: Record<string, string> = {}, id = PROJECT) {
    return POST(new Request("http://nexus.test/x", {
      method: "POST", body: typeof body === "string" ? body : JSON.stringify(body),
      headers: { host: "nexus.test", origin: "http://nexus.test", "content-type": "application/json", ...headers },
    }), { params: Promise.resolve({ id }) });
  }

  it("passes on only its own fields, without an Idempotency-Key", async () => {
    api.POST.mockResolvedValue({
      response: { status: 200 }, data: { created: 1, alreadyImported: 2, newLabels: ["a"], items: [{ key: "A-1" }] },
    });
    const response = await send({ ...valid, projectId: "other", extra: 1 });
    expect(await response.json()).toEqual({ created: 1, alreadyImported: 2, newLabels: ["a"] });
    expect(api.POST.mock.lastCall![1]).toEqual({ params: { path: { projectId: PROJECT } }, body: valid });
  });

  it("refuses other origins, types and bodies before calling the API", async () => {
    expect((await send(valid, { origin: "https://evil.test" })).status).toBe(403);
    expect((await send(valid, { "content-type": "text/plain" })).status).toBe(415);
    expect((await send(valid, {}, "../me")).status).toBe(404);
    // A missing or wrong dryRun must never become a real import.
    for (const bad of ["", "{", "null", "[]", { ...valid, dryRun: undefined }, { ...valid, dryRun: "true" },
      { ...valid, items: {} }, { ...valid, source: 1 }]) {
      expect((await send(bad)).status, JSON.stringify(bad)).toBe(400);
    }
    expect((await send({ ...valid, items: ["x".repeat(1_000_000)] })).status).toBe(413);
    jar.get.mockReturnValue(undefined);
    expect((await send(valid)).status).toBe(401);
    expect(api.POST).not.toHaveBeenCalled();
  });

  it("explains a refusal and a timeout without the API's own text", async () => {
    api.POST.mockResolvedValueOnce({ response: { status: 409 }, error: { error: "label_limit_reached", message: "internal" } });
    const refused = await send(valid);
    expect(refused.status).toBe(409);
    expect((await refused.json()).error).toContain("200 labels");
    api.POST.mockRejectedValueOnce(new Error("timeout"));
    expect((await send(valid)).status).toBe(504);
  });
});

describe("the export", () => {
  const issue = (n: number) => ({
    id: `0b6f7a3e-1111-4222-8333-44445555666${n}`, key: `A-${n}`, title: `T${n}`, description: null, status: "IN_REVIEW",
    priority: "HIGH", createdAt: "2020-01-02T03:04:05Z", assigneeId: "person", creatorId: "person", version: 3,
    labels: [{ id: "label", name: "Bug", color: "#AA0000" }],
  });
  const download = (query = "") => GET(new Request("http://nexus.test/x" + query), { params: Promise.resolve({ id: PROJECT }) });

  function pages(...answers: unknown[]) {
    let next = 0;
    api.GET.mockImplementation((path: string) => Promise.resolve(path === "/projects/{id}"
      ? { response: { status: 200 }, data: { key: 'A"\r\nX: 1', name: "P" } } : answers[next++]));
  }
  const page = (items: unknown[], nextCursor: string | null) => ({ response: { status: 200 }, data: { items, nextCursor } });

  it("has every page, no people, and can be imported again", async () => {
    pages(page([issue(1), issue(2)], "c"), page([issue(3)], null));
    const response = await download();
    expect(response.headers.get("content-disposition")).toBe('attachment; filename="nexus-AX1-issues.json"');
    const text = await response.text();
    expect(text).not.toContain("person");
    expect(JSON.parse(text)).not.toHaveProperty("part");
    expect(parseFile(text)).toMatchObject({
      kind: "ready", source: "NEXUS", notes: [],
      items: [1, 2, 3].map((n) => ({
        externalId: issue(n).id, title: `T${n}`, status: "IN_REVIEW", priority: "HIGH", labels: [{ name: "Bug", color: "#AA0000" }],
      })),
    });
    expect(api.GET.mock.calls.map((call) => call[1].params.query?.cursor)).toEqual([undefined, undefined, "c"]);
  });

  it("splits an export with a cursor for the next importable part", async () => {
    const full = page(Array.from({ length: 50 }, () => issue(1)), "continuation");
    pages(...Array.from({ length: 25 }, () => full), page([issue(2)], null));
    const first = await download();
    expect(first.headers.get("X-Nexus-Next-Cursor")).toBe("continuation");
    expect(first.headers.get("content-disposition")).toContain('filename="nexus-AX1-issues-partial.json"');
    const firstFile = await first.json();
    expect(firstFile.part).toEqual({ first: true, last: false });
    expect(firstFile.issues).toHaveLength(1250);
    expect(parseFile(JSON.stringify(firstFile))).toMatchObject({ notes: [expect.stringContaining("has more issues"), expect.anything()] });
    const second = await download("?cursor=continuation");
    expect(second.headers.get("X-Nexus-Next-Cursor")).toBeNull();
    expect(second.headers.get("content-disposition")).toContain("-partial.json");
    const secondFile = await second.json();
    expect(secondFile.part).toEqual({ first: false, last: true });
    expect(secondFile.issues).toHaveLength(1);
    expect(parseFile(JSON.stringify(secondFile))).toMatchObject({ notes: [expect.stringContaining("Import the other parts too")] });
    expect(api.GET.mock.lastCall![1].params.query.cursor).toBe("continuation");
  });

  it("marks a middle part, and the importer warns about a damaged mark too", async () => {
    pages(...Array.from({ length: 25 }, () => page(Array.from({ length: 50 }, () => issue(1)), "more")));
    const middle = await (await download("?cursor=continuation")).json();
    expect(middle.part).toEqual({ first: false, last: false });
    for (const part of [middle.part, null, true, {}, { last: "true" }]) {
      expect(parseFile(JSON.stringify({ ...middle, part }))).toMatchObject({
        notes: expect.arrayContaining([expect.stringContaining("only part of an export")]),
      });
    }
  });

  it("is valid for a project without issues", async () => {
    pages(page([], null));
    expect(JSON.parse(await (await download()).text()).issues).toEqual([]);
  });

  it("fails instead of ending early when a later page fails", async () => {
    pages(page([issue(1)], "c"), { response: { status: 503 }, error: {} });
    expect((await download()).status).toBe(503);
  });

  it("answers with the API's status when the caller cannot see the project", async () => {
    api.GET.mockResolvedValue({ response: { status: 404 }, error: { error: "project_not_found", message: "internal" } });
    const response = await download();
    expect(response.status).toBe(404);
    expect(await response.text()).not.toContain("internal");
    expect(response.headers.get("content-disposition")).toBeNull();
    jar.get.mockReturnValue(undefined);
    expect((await download()).status).toBe(401);
  });
});

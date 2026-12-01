import { beforeEach, describe, expect, it, vi } from "vitest";
import { GET } from "../src/app/issues/[id]/comments/route";
import { reconcile, type Comment } from "../src/lib/comments";

const { api, jar } = vi.hoisted(() => ({
  api: { GET: vi.fn() }, jar: { get: vi.fn(), set: vi.fn(), delete: vi.fn() },
}));
vi.mock("server-only", () => ({}));
vi.mock("@/server/api", () => ({ nexusApi: () => api }));
vi.mock("@/server/session", () => ({ ACCESS_COOKIE: "nx_at", requestClientIp: () => Promise.resolve(null) }));
vi.mock("next/headers", () => ({ cookies: () => Promise.resolve(jar) }));

const ISSUE = "11111111-1111-4111-8111-111111111111";
const comment = (n: number, body = `c${n}`): Comment =>
  ({ id: `id-${n}`, body, authorName: "A", createdAt: `2026-01-01T00:00:0${n}Z` });
const bodies = (list: Comment[]) => list.map((c) => c.body);

beforeEach(() => [api.GET, jar.get, jar.set, jar.delete].forEach((mock) => mock.mockReset()));

describe("reading the comments on screen again", () => {
  it("keeps a new comment of mine that is on a page not loaded yet", () => {
    const shown = reconcile([comment(1), comment(2), comment(9, "mine")], [comment(1), comment(2)], false, new Set(["id-9"]));
    expect(bodies(shown)).toEqual(["c1", "c2", "mine"]);
  });

  it("removes what was deleted and takes what was edited", () => {
    const shown = reconcile([comment(1), comment(2), comment(9, "mine")], [comment(2, "edited")], false, new Set(["id-9"]));
    expect(bodies(shown)).toEqual(["edited", "mine"]);
  });

  it("trusts a complete read alone, even about my comment", () => {
    expect(bodies(reconcile([comment(1), comment(9, "mine")], [comment(1)], true, new Set(["id-9"])))).toEqual(["c1"]);
  });

  it("shows my comment once, with the server's copy, when a read returns it", () => {
    expect(bodies(reconcile([comment(9, "mine")], [comment(9, "server")], false, new Set(["id-9"])))).toEqual(["server"]);
  });

  it("never brings back one that I deleted here", () => {
    expect(reconcile([], [], false, new Set(["id-9"]))).toEqual([]);
  });
});

describe("the background comments route", () => {
  const read = (id = ISSUE, query = "") =>
    GET(new Request(`http://nexus.test/issues/${id}/comments${query}`), { params: Promise.resolve({ id }) });

  it("answers 401 without a token and 404 for a bad id, and calls nothing", async () => {
    expect((await read()).status).toBe(401);
    jar.get.mockReturnValue({ value: "token" });
    expect((await read("../me")).status).toBe(404);
    expect(api.GET).not.toHaveBeenCalled();
  });

  it("returns one page, and never touches a cookie", async () => {
    jar.get.mockReturnValue({ value: "token" });
    api.GET.mockResolvedValue({ data: { items: [comment(1)], nextCursor: "n", other: "x" }, response: { status: 200 } });
    const response = await read(ISSUE, "?cursor=a%2Bb&issueId=other");
    expect(await response.json()).toEqual({ items: [comment(1)], nextCursor: "n" });
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    expect(api.GET).toHaveBeenCalledExactlyOnceWith("/issues/{issueId}/comments", {
      params: { path: { issueId: ISSUE }, query: { limit: 100, cursor: "a+b" } },
    });
    expect(jar.set).not.toHaveBeenCalled();
    expect(jar.delete).not.toHaveBeenCalled();
  });

  it("passes on a refusal without its text, and anything else is unavailable", async () => {
    jar.get.mockReturnValue({ value: "token" });
    api.GET.mockResolvedValueOnce({ response: { status: 404 }, error: { message: "internal" } })
      .mockResolvedValueOnce({ response: { status: 500 } }).mockRejectedValueOnce(new Error("down"));
    const hidden = await read();
    expect([hidden.status, await hidden.text()]).toEqual([404, ""]);
    expect((await read()).status).toBe(503);
    expect((await read()).status).toBe(503);
  });
});

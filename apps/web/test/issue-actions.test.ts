import { beforeEach, describe, expect, it, vi } from "vitest";
import { deleteComment, editComment, readVersion, saveIssue, setLabel } from "../src/app/issues/[id]/actions";

const { api } = vi.hoisted(() => ({ api: { GET: vi.fn(), POST: vi.fn(), PATCH: vi.fn(), PUT: vi.fn(), DELETE: vi.fn() } }));
vi.mock("server-only", () => ({}));
vi.mock("@/server/session", () => ({ signedInApi: () => Promise.resolve(api) }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error(path); } }));

const ok = (data?: unknown) => ({ response: { ok: true, status: 200 }, data });
const refused = (status: number, error: string) => ({ response: { ok: false, status }, error: { error } });
const base = { title: "T", description: "D", priority: "LOW", status: "TODO", assigneeId: "" };

function edit(changes: Partial<typeof base>) {
  const form = new FormData();
  form.set("id", "issue");
  form.set("expectedVersion", "5");
  for (const [name, value] of Object.entries(base)) form.set("base_" + name, value);
  for (const [name, value] of Object.entries({ ...base, ...changes })) form.set(name, value);
  return form;
}

beforeEach(() => Object.values(api).forEach((method) => method.mockReset()));

describe("saving an issue", () => {
  it("conditions each write on the version the previous one produced", async () => {
    api.PATCH.mockResolvedValueOnce(ok({ version: 6 })).mockResolvedValueOnce(ok({ version: 8 }));
    api.PUT.mockResolvedValueOnce(ok({ version: 7 }));
    await expect(saveIssue({ kind: "idle" }, edit({ title: "New", assigneeId: "ana", status: "IN_PROGRESS" })))
      .rejects.toThrow("/issues/issue");
    expect(api.PATCH.mock.calls[0][1].body).toEqual({ title: "New", expectedVersion: 5 });
    expect(api.PUT.mock.calls[0][1].body).toEqual({ assigneeId: "ana", expectedVersion: 6 });
    expect(api.PATCH.mock.calls[1]).toEqual(["/issues/{id}/status",
      { params: { path: { id: "issue" } }, body: { status: "IN_PROGRESS", expectedVersion: 7 } }]);
  });

  it("writes nothing when nothing changed", async () => {
    await expect(saveIssue({ kind: "idle" }, edit({}))).rejects.toThrow("/issues/issue");
    expect(api.PATCH).not.toHaveBeenCalled();
    expect(api.PUT).not.toHaveBeenCalled();
  });

  it("returns only what is not saved yet, on the version that was produced", async () => {
    api.PATCH.mockResolvedValueOnce(ok({ version: 6 })).mockResolvedValueOnce(refused(409, "invalid_transition"));
    api.GET.mockResolvedValue(ok({ ...base, title: "New", version: 6 }));
    expect(await saveIssue({ kind: "idle" }, edit({ title: "New", status: "DONE" }))).toEqual({
      kind: "partial", message: expect.stringContaining("not allowed"),
      current: { ...base, title: "New", version: 6 }, draft: { status: "DONE" },
    });
  });

  it("is a plain error when the first write is refused", async () => {
    api.PUT.mockResolvedValue(refused(400, "invalid_assignee"));
    const state = await saveIssue({ kind: "idle" }, edit({ assigneeId: "ana", status: "IN_PROGRESS" }));
    expect(state).toEqual({ kind: "error", message: expect.stringContaining("cannot see the project") });
    expect(api.PATCH).not.toHaveBeenCalled();
  });

  it("never retries a conflict, at any step", async () => {
    api.PATCH.mockResolvedValueOnce(ok({ version: 6 }));
    api.PUT.mockResolvedValueOnce(refused(409, "version_conflict"));
    api.GET.mockResolvedValue(ok({ ...base, title: "Theirs", version: 7 }));
    expect(await saveIssue({ kind: "idle" }, edit({ title: "New", assigneeId: "ana" }))).toEqual({
      kind: "conflict", current: { ...base, title: "Theirs", version: 7 }, draft: { assigneeId: "ana" },
    });
    expect(api.PUT).toHaveBeenCalledOnce();
  });
});

describe("editing a comment", () => {
  const theirs = { id: "c", body: "theirs", authorName: "A", createdAt: "2026-11-30T12:00:00Z", version: 4 };

  it("is conditioned on the given version", async () => {
    api.PATCH.mockResolvedValue(ok({ version: 3 }));
    expect(await editComment("i", "c", "mine", 2)).toEqual({ kind: "saved", version: 3 });
    expect(api.PATCH.mock.calls[0][1].body).toEqual({ body: "mine", expectedVersion: 2 });
  });

  it("hands a conflict back without retrying, and finds the comment on a later page", async () => {
    api.PATCH.mockResolvedValue(refused(409, "version_conflict"));
    api.GET.mockResolvedValueOnce(ok({ items: [], nextCursor: "n" })).mockResolvedValueOnce(ok({ items: [theirs] }));
    expect(await editComment("i", "c", "mine", 2)).toEqual({ kind: "conflict", current: theirs });
    expect(api.PATCH).toHaveBeenCalledOnce();
    expect(api.GET.mock.calls[1][1].params.query.cursor).toBe("n");
  });

  it("recognises its own earlier save when only the answer was lost", async () => {
    api.PATCH.mockResolvedValue(refused(409, "version_conflict"));
    api.GET.mockResolvedValue(ok({ items: [{ ...theirs, body: "mine" }] }));
    expect(await editComment("i", "c", "mine", 2)).toEqual({ kind: "saved", version: 4 });
  });

  it("reads a bounded number of pages", async () => {
    api.PATCH.mockResolvedValue(refused(409, "version_conflict"));
    api.GET.mockResolvedValue(ok({ items: [], nextCursor: "again" }));
    expect((await editComment("i", "c", "mine", 2)).kind).toBe("error");
    expect(api.GET).toHaveBeenCalledTimes(10);
  });

  it("sends no blank text", async () => {
    expect((await editComment("i", "c", "  ", 2)).kind).toBe("error");
    expect(api.PATCH).not.toHaveBeenCalled();
  });
});

describe("other issue actions", () => {
  it("counts a comment that is already gone as deleted, but not a refusal", async () => {
    api.DELETE.mockResolvedValueOnce(refused(404, "comment_not_found")).mockResolvedValueOnce(refused(403, "forbidden"));
    expect(await deleteComment("i", "c")).toBeNull();
    expect(await deleteComment("i", "c")).toContain("permission");
  });

  it("adds or removes a label, and reports a refusal", async () => {
    api.POST.mockResolvedValue(ok());
    api.DELETE.mockResolvedValue(refused(404, "label_not_found"));
    expect(await setLabel("i", "l", true)).toBeNull();
    expect(await setLabel("i", "l", false)).toContain("deleted");
  });

  it("reads version 0 as a version, not as a failure", async () => {
    api.GET.mockResolvedValueOnce(ok({ version: 0 })).mockResolvedValueOnce(refused(404, "issue_not_found"));
    expect(await readVersion("i")).toBe(0);
    expect(await readVersion("i")).toBeNull();
  });
});

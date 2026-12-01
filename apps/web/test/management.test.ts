import { beforeEach, describe, expect, it, vi } from "vitest";
import { changePassword, deactivateAccount } from "../src/app/account/actions";
import { trashIssue } from "../src/app/issues/[id]/actions";
import { changeRole, removeMember } from "../src/app/organizations/[id]/members/actions";
import { deleteLabel, updateLabel } from "../src/app/projects/[id]/labels/actions";
import { addProjectMember, changeVisibility, removeProjectMember, setArchived } from "../src/app/projects/[id]/settings/actions";
import { restoreIssue } from "../src/app/projects/[id]/trash/actions";
import { change } from "../src/lib/change";

const { api, clearTokens, refresh } = vi.hoisted(() => ({
  api: { GET: vi.fn(), POST: vi.fn(), PATCH: vi.fn(), PUT: vi.fn(), DELETE: vi.fn() }, clearTokens: vi.fn(), refresh: vi.fn(),
}));
vi.mock("server-only", () => ({}));
vi.mock("@/server/session", () => ({ signedInApi: () => Promise.resolve(api), clearTokens }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error("to " + path); } }));
vi.mock("next/cache", () => ({ refresh }));

const ok = { response: { ok: true, status: 204 } };
const refused = (error: string) => ({ response: { ok: false, status: 409 }, error: { error } });
const formOf = (fields: Record<string, string>) => {
  const form = new FormData();
  for (const [name, value] of Object.entries(fields)) form.set(name, value);
  return form;
};

beforeEach(() => [...Object.values(api), clearTokens, refresh].forEach((mock) => mock.mockReset()));

describe("changes", () => {
  const changes: [string, () => Promise<unknown>][] = [
    ["role", () => changeRole("o", "u", formOf({ role: "ADMIN" }))],
    ["remove a member", () => removeMember("o", "u", false)],
    ["visibility", () => changeVisibility("p", formOf({ visibility: "PRIVATE" }))],
    ["archive", () => setArchived("p", true)],
    ["restore", () => setArchived("p", false)],
    ["remove from the project", () => removeProjectMember("p", "u")],
    ["rename a label", () => updateLabel("p", "l", formOf({ name: "n", color: "#aabbcc" }))],
    ["delete a label", () => deleteLabel("p", "l")],
    ["restore an issue", () => restoreIssue("i", 3)],
  ];

  it.each(changes)("%s: no Idempotency-Key (an old answer must never be replayed), then refreshes", async (_, run) => {
    for (const method of Object.values(api)) method.mockResolvedValue(ok);
    expect(await run()).toBeNull();
    const calls = Object.values(api).flatMap((method) => method.mock.calls);
    expect(calls).toHaveLength(1);
    expect(JSON.stringify(calls[0])).not.toContain("Idempotency-Key");
    expect(refresh).toHaveBeenCalledOnce();
  });

  it.each(changes)("%s: explains a refusal and does not refresh", async (_, run) => {
    for (const method of Object.values(api)) method.mockResolvedValue(refused("forbidden"));
    expect(await run()).toContain("permission");
    expect(refresh).not.toHaveBeenCalled();
  });

  it("explains an unreachable API", async () => {
    expect(await change(Promise.reject(new Error("down")))).toBeTruthy();
  });
});

describe("things that redirect", () => {
  it("leaves an organization only when the API accepts it", async () => {
    api.DELETE.mockResolvedValueOnce(refused("last_owner")).mockResolvedValueOnce(ok);
    expect(await removeMember("o", "me", true)).toContain("at least one owner");
    await expect(removeMember("o", "me", true)).rejects.toThrow("to /dashboard");
  });

  it("trashes an issue only at the version on screen", async () => {
    api.DELETE.mockResolvedValueOnce(refused("version_conflict")).mockResolvedValueOnce(ok);
    expect(await trashIssue("i", "p", 7)).toContain("Someone else changed this");
    await expect(trashIssue("i", "p", 7)).rejects.toThrow("to /projects/p");
    expect(api.DELETE.mock.calls[0][1].params.query).toEqual({ expectedVersion: 7 });
  });

  it("forgets this browser's session only after the password or the account really changed", async () => {
    const form = formOf({ currentPassword: " old ", newPassword: " new pass ", confirmation: " new pass " });
    api.POST.mockResolvedValueOnce(refused("invalid_current_password"));
    expect(await changePassword(form)).toContain("current password is wrong");
    api.POST.mockResolvedValueOnce(refused("sole_owner"));
    expect(await deactivateAccount(form)).toContain("only owner");
    expect(clearTokens).not.toHaveBeenCalled();

    api.POST.mockResolvedValue(ok);
    await expect(changePassword(form)).rejects.toThrow("to /login?notice=password-reset");
    expect(api.POST.mock.lastCall![1].body).toEqual({ currentPassword: " old ", newPassword: " new pass " });   // verbatim
    await expect(deactivateAccount(form)).rejects.toThrow("to /login?notice=deactivated");
    expect(clearTokens).toHaveBeenCalledTimes(2);
  });

  it("does not send passwords that differ", async () => {
    expect(await changePassword(formOf({ currentPassword: "a", newPassword: "b", confirmation: "c" }))).toContain("different");
    expect(api.POST).not.toHaveBeenCalled();
  });
});

it("adding a project member is a creation: it keeps its key, and its empty answer is a success", async () => {
  const form = formOf({ projectId: "p", email: " a@b.test ", requestKey: "k:1" });
  api.POST.mockResolvedValueOnce({ response: { ok: true, status: 201 } }).mockResolvedValueOnce(refused("already_project_member"));
  expect(await addProjectMember({ error: null }, form)).toEqual({ error: null, done: "Member added." });
  expect(api.POST.mock.calls[0][1]).toMatchObject({ headers: { "Idempotency-Key": "k:1" }, body: { email: "a@b.test" } });
  expect((await addProjectMember({ error: null }, form)).error).toContain("already in the project");
});

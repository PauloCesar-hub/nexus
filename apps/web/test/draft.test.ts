import { beforeEach, describe, expect, it, vi } from "vitest";
import { addMember } from "../src/app/organizations/[id]/members/actions";
import { createOrganization, createProject } from "../src/app/projects/actions";

const { post, refresh } = vi.hoisted(() => ({ post: vi.fn(), refresh: vi.fn() }));
vi.mock("@/server/session", () => ({ signedInApi: () => Promise.resolve({ POST: post }) }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error(path); } }));
vi.mock("next/cache", () => ({ refresh }));

function formOf(fields: Record<string, string>) {
  const form = new FormData();
  for (const [name, value] of Object.entries(fields)) form.set(name, value);
  return form;
}

beforeEach(() => {
  post.mockReset();
  refresh.mockReset();
});

const actions = [
  ["organization", createOrganization, { name: "Acme", slug: "acme" }],
  ["project", createProject, { organizationId: "org", name: "Web", key: "WEB", visibility: "PRIVATE" }],
  ["member", addMember, { organizationId: "org", email: "a@b.test", role: "MEMBER" }],
] as const;

describe.each(actions)("creating a(n) %s", (_name, action, fields) => {
  it("sends nothing without a request key", async () => {
    expect((await action({ error: null }, formOf(fields))).error).toBeTruthy();
    expect(post).not.toHaveBeenCalled();
  });

  it("asks for an identical retry when the result is unknown", async () => {
    const form = formOf({ ...fields, requestKey: "k:1" });
    post.mockRejectedValueOnce(new Error("lost"))
      .mockResolvedValueOnce({ response: { status: 503 }, error: {} })
      .mockResolvedValueOnce({ response: { status: 409 }, error: { error: "idempotency_request_in_progress" } });
    for (let i = 0; i < 3; i++) {
      expect((await action({ error: null }, form)).error).toContain("same details");
    }
    expect(post.mock.calls[1]).toEqual(post.mock.calls[0]);
    expect(post.mock.calls[0][1].headers).toEqual({ "Idempotency-Key": "k:1" });
    expect(refresh).not.toHaveBeenCalled();
  });

  it("explains a refusal", async () => {
    post.mockResolvedValue({ response: { status: 403 }, error: { error: "forbidden" } });
    expect((await action({ error: null }, formOf({ ...fields, requestKey: "k:1" }))).error).toContain("permission");
  });
});

it("opens what was created, and refreshes the member list", async () => {
  post.mockResolvedValue({ response: { status: 201 }, data: { id: "new-id" } });
  await expect(createOrganization({ error: null }, formOf({ ...actions[0][2], requestKey: "k" })))
    .rejects.toThrow("/projects?org=new-id");
  await expect(createProject({ error: null }, formOf({ ...actions[1][2], requestKey: "k" })))
    .rejects.toThrow("/projects/new-id");
  expect(await addMember({ error: null }, formOf({ ...actions[2][2], requestKey: "k" })))
    .toEqual({ error: null, done: "Member added." });
  expect(refresh).toHaveBeenCalledOnce();
});

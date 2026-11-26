import { beforeEach, describe, expect, it, vi } from "vitest";
import { createIssue } from "../src/app/projects/[id]/actions";

const { post } = vi.hoisted(() => ({ post: vi.fn() }));
vi.mock("@/server/session", () => ({ signedInApi: () => Promise.resolve({ POST: post }) }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error(path); } }));

function draft(key?: string) {
  const form = new FormData();
  form.set("projectId", "project-id");
  form.set("title", "One issue");
  if (key) form.set("requestKey", key);
  return form;
}

describe("creating an issue with a retry key", () => {
  beforeEach(() => post.mockReset());

  it("resends the same request after the response is lost", async () => {
    post.mockRejectedValueOnce(new Error("response lost after commit"))
      .mockResolvedValueOnce({ response: { status: 201 }, data: { id: "issue-id" } });
    const form = draft("draft:1");
    const result = await createIssue({ error: null }, form);
    expect(result.error).toContain("same details");
    await expect(createIssue(result, form)).rejects.toThrow("/issues/issue-id");
    expect(post).toHaveBeenCalledTimes(2);
    expect(post.mock.calls[1]).toEqual(post.mock.calls[0]);
    expect(post.mock.calls[0]).toEqual(["/issues", expect.objectContaining({
      headers: { "Idempotency-Key": "draft:1" },
    })]);
  });

  it("handles an in-progress response and keeps the same retry guidance", async () => {
    post.mockResolvedValue({
      response: { status: 409 }, error: { error: "idempotency_request_in_progress" },
    });
    expect((await createIssue({ error: null }, draft("draft:2"))).error).toContain("same details");
  });

  it("does not send an unprotected mutation without a key", async () => {
    expect((await createIssue({ error: null }, draft())).error).toBeTruthy();
    expect(post).not.toHaveBeenCalled();
  });
});

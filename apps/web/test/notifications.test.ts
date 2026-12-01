import { beforeEach, describe as group, expect, it, vi } from "vitest";
import { markRead, openNotification } from "../src/app/notifications/actions";
import { GET } from "../src/app/notifications/count/route";
import { badgeText, describe, parseUnread } from "../src/lib/notifications";
import { config } from "../src/proxy";

const { api, jar, refresh } = vi.hoisted(() => ({
  api: { GET: vi.fn(), POST: vi.fn() }, jar: { get: vi.fn(), set: vi.fn(), delete: vi.fn() }, refresh: vi.fn(),
}));
vi.mock("server-only", () => ({}));
vi.mock("@/server/api", () => ({ nexusApi: () => api }));
vi.mock("@/server/session", () => ({
  ACCESS_COOKIE: "nx_at", requestClientIp: () => Promise.resolve(null), signedInApi: () => Promise.resolve(api),
}));
vi.mock("next/headers", () => ({ cookies: () => Promise.resolve(jar) }));
vi.mock("next/cache", () => ({ refresh }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error("to " + path); } }));

const ID = "11111111-1111-4111-8111-111111111111", ISSUE = "22222222-2222-4222-8222-222222222222";

beforeEach(() => [api.GET, api.POST, jar.get, jar.set, jar.delete, refresh].forEach((mock) => mock.mockReset()));

group("the background count", () => {
  it("and the comments of an issue are the only paths proxy.ts skips, so they never renew the session", () => {
    const matcher = new RegExp("^" + config.matcher[0] + "$");
    for (const path of ["/notifications/count", `/issues/${ID}/comments`, "/issues/ABCDEF12-aaaa-4aaa-8aaa-aaaaaaaaaaaa/comments"]) {
      expect(matcher.test(path), path).toBe(false);
    }
    for (const path of ["/", "/notifications", "/notifications/count/x", "/notifications/counts",
      "/x/notifications/count", "/dashboard", "/issues/1", `/issues/${ID}`, `/issues/${ID}/comments/x`, "/issues/comments",
      `/issues/${ID}/x/comments`, `/x/issues/${ID}/comments`, "/issues/../comments", "/events/projects/1"]) {
      expect(matcher.test(path), path).toBe(true);
    }
  });

  it("answers 401 without a token, and calls nothing", async () => {
    expect((await GET()).status).toBe(401);
    expect(api.GET).not.toHaveBeenCalled();
  });

  it("returns only the number, and never touches a cookie", async () => {
    jar.get.mockReturnValue({ value: "token" });
    api.GET.mockResolvedValue({ data: { unread: 3, other: "x" }, response: { status: 200 } });
    const response = await GET();
    expect(await response.json()).toEqual({ unread: 3 });
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    expect(api.GET).toHaveBeenCalledExactlyOnceWith("/me/notifications/unread-count");
    expect(jar.set).not.toHaveBeenCalled();
    expect(jar.delete).not.toHaveBeenCalled();
  });

  it("tells an expired session from an unavailable API", async () => {
    jar.get.mockReturnValue({ value: "token" });
    api.GET.mockResolvedValueOnce({ response: { status: 401 } }).mockRejectedValueOnce(new Error("down"));
    expect((await GET()).status).toBe(401);
    expect((await GET()).status).toBe(503);
  });
});

group("reading notifications", () => {
  it("marks one, or all of them, and refreshes the list", async () => {
    api.POST.mockResolvedValue({ response: { ok: true } });
    expect(await markRead(ID)).toBeNull();
    expect(await markRead()).toBeNull();
    expect(api.POST.mock.calls).toEqual([
      ["/me/notifications/{id}/read", { params: { path: { id: ID } } }], ["/me/notifications/read-all"],
    ]);
    expect(refresh).toHaveBeenCalledTimes(2);
  });

  it("reports a refusal without refreshing", async () => {
    api.POST.mockResolvedValue({ response: { ok: false }, error: { error: "notification_not_found" } });
    expect(await markRead(ID)).toContain("no longer available");
    expect(refresh).not.toHaveBeenCalled();
  });

  it("opens the issue even if it cannot be marked as read", async () => {
    const form = new FormData();
    form.set("id", ID);
    form.set("issueId", ISSUE);
    api.POST.mockRejectedValue(new Error("down"));
    await expect(openNotification(form)).rejects.toThrow("to /issues/" + ISSUE);
  });

  it("only ever redirects to an issue id", async () => {
    for (const bad of ["//evil.test", "../login", "https://evil.test", ""]) {
      const form = new FormData();
      form.set("id", ID);
      form.set("issueId", bad);
      await expect(openNotification(form)).rejects.toThrow("to /notifications");
    }
    expect(api.POST).not.toHaveBeenCalled();
  });
});

group("texts", () => {
  it("describes every type, and a new or incomplete one too", () => {
    expect(describe({ type: "ISSUE_ASSIGNED" })).toContain("assigned");
    expect(describe({ type: "ISSUE_CREATED" })).toContain("New issue");
    expect(describe({ type: "ISSUE_STATUS_CHANGED", data: { from: "TODO", to: "IN_PROGRESS" } }))
      .toBe("Status changed from To do to In progress");
    expect(describe({ type: "ISSUE_STATUS_CHANGED", data: { from: 1 } })).toBe("Status changed");
    expect(describe({ type: "SOMETHING_NEW" })).toBe("Something changed in this issue");
  });

  it("accepts only a whole number that is not negative", () => {
    expect(parseUnread({ unread: 0 })).toBe(0);
    for (const bad of [null, undefined, "3", {}, { unread: "3" }, { unread: -1 }, { unread: 1.5 }, { unread: NaN }]) {
      expect(parseUnread(bad)).toBeNull();
    }
    expect([1, 99, 100].map(badgeText)).toEqual(["1", "99", "99+"]);
  });
});

import { beforeEach, describe, expect, it, vi } from "vitest";
import { addTeamMember, createTeam, updateTeam } from "../src/app/organizations/[id]/teams/actions";
import { POST } from "../src/app/projects/[id]/assistant/ask/route";
import { eventName, metadataText } from "../src/lib/audit";
import { readCapped } from "../src/lib/capped";

const { api, jar, nexusApi } = vi.hoisted(() => {
  const methods = { GET: vi.fn(), POST: vi.fn(), PATCH: vi.fn(), PUT: vi.fn() };
  return { api: methods, jar: { get: vi.fn() }, nexusApi: vi.fn(() => methods) };
});
vi.mock("server-only", () => ({}));
vi.mock("@/server/api", () => ({ nexusApi }));
vi.mock("@/server/config", () => ({ config: { assistantTimeoutMs: 180_000 } }));
vi.mock("@/server/session", () => ({
  ACCESS_COOKIE: "nx_at", requestClientIp: () => Promise.resolve("192.0.2.1"), signedInApi: () => Promise.resolve(api),
}));
vi.mock("next/headers", () => ({ cookies: () => Promise.resolve(jar) }));
vi.mock("next/cache", () => ({ refresh: vi.fn() }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error("to " + path); } }));

const PROJECT = "11111111-1111-4111-8111-111111111111";

beforeEach(() => {
  [...Object.values(api), jar.get].forEach((mock) => mock.mockReset());
  nexusApi.mockClear();
  jar.get.mockReturnValue({ value: "token" });
});

function ask(body: BodyInit, headers: Record<string, string> = {}, id = PROJECT) {
  const request = new Request("http://nexus.test/projects/x/assistant/ask", {
    method: "POST", body,
    headers: { host: "nexus.test", origin: "http://nexus.test", "content-type": "application/json", ...headers },
  });
  return POST(request, { params: Promise.resolve({ id }) });
}

describe("asking the assistant", () => {
  const question = JSON.stringify({ question: "What is open?" });

  it("uses the long deadline, and returns only what the page shows", async () => {
    api.POST.mockResolvedValue({
      response: { status: 200 },
      data: { answer: "Two issues", outcome: "ANSWERED", model: "m", toolCalls: [{ tool: "search_issues", outcome: "OK" }] },
    });
    const response = await ask(question);
    expect(await response.json()).toEqual({ answer: "Two issues", outcome: "ANSWERED", tools: ["search_issues"] });
    expect(nexusApi).toHaveBeenCalledWith("token", "192.0.2.1", 180_000);
    expect(api.POST.mock.lastCall![1]).toEqual({ params: { path: { projectId: PROJECT } }, body: { question: "What is open?" } });
  });

  it("refuses other origins, other types, and bad input, before calling the API", async () => {
    expect((await ask(question, { origin: "https://evil.test" })).status).toBe(403);
    expect((await ask(question, { origin: "null" })).status).toBe(403);
    expect((await ask(question, { origin: "http://nexus.test.evil.test" })).status).toBe(403);
    expect((await ask(question, { "content-type": "text/plain" })).status).toBe(415);
    expect((await ask(question, {}, "../me")).status).toBe(404);
    for (const bad of ["", "{", "null", "[]", '{"question":1}', '{"question":"  "}']) {
      expect((await ask(bad)).status, bad).toBe(400);
    }
    expect((await ask(JSON.stringify({ question: "é".repeat(10_000) }))).status).toBe(413);
    jar.get.mockReturnValue(undefined);
    expect((await ask(question)).status).toBe(401);
    expect(api.POST).not.toHaveBeenCalled();
  });

  it("explains a refusal and a timeout without the API's own text", async () => {
    api.POST.mockResolvedValueOnce({ response: { status: 503 }, error: { error: "ai_disabled", message: "internal" } });
    const off = await ask(question);
    expect(off.status).toBe(503);
    expect(await off.json()).toEqual({ error: expect.stringContaining("turned off") });
    api.POST.mockRejectedValueOnce(new Error("timeout"));
    expect((await ask(question)).status).toBe(504);
  });
});

it("stops reading a body as soon as it is too big", async () => {
  let pulled = 0;
  const endless = new ReadableStream<Uint8Array>({
    pull(controller) {
      pulled++;
      controller.enqueue(new Uint8Array(1_000));
    },
  });
  const request = new Request("http://nexus.test", { method: "POST", body: endless, duplex: "half" } as RequestInit);
  expect(await readCapped(request, 10_000)).toBeNull();
  expect(pulled).toBeLessThan(20);
  const split = new Request("http://nexus.test", { method: "POST", body: "é€😀" });
  expect(await readCapped(split, 9)).toBe("é€😀");   // exactly 9 bytes
});

describe("teams", () => {
  const form = new FormData();
  form.set("name", "Platform");
  form.set("slug", "platform");
  form.set("organizationId", "o");
  form.set("requestKey", "k:1");

  it("keep the key when created, and the version when changed", async () => {
    api.POST.mockResolvedValue({ response: { ok: true, status: 201 }, data: { id: "t" } });
    await expect(createTeam({ error: null }, form)).rejects.toThrow("to /organizations/o/teams/t");
    expect(api.POST.mock.lastCall![1].headers).toEqual({ "Idempotency-Key": "k:1" });
    api.PATCH.mockResolvedValue({ response: { ok: true } });
    expect(await updateTeam("o", "t", 0, form)).toBeNull();
    expect(api.PATCH.mock.lastCall![1].body).toEqual({ name: "Platform", description: "", expectedVersion: 0 });
  });

  it("need a chosen person", async () => {
    expect(await addTeamMember("o", "t", new FormData())).toContain("Choose");
    expect(api.PUT).not.toHaveBeenCalled();
  });
});

describe("the audit log's texts", () => {
  it("reads both styles of event name", () => {
    expect(eventName("ISSUE_STATUS_CHANGED")).toBe("Issue status changed");
    expect(eventName("issue.statusChanged")).toBe("Issue status changed");
    expect(eventName(undefined)).toBe("");
  });

  it("shows metadata as text, without empty values", () => {
    expect(metadataText({ from: "TODO", none: null, count: 0, ids: ["a"] })).toBe('from: TODO - count: 0 - ids: ["a"]');
    expect(metadataText(undefined)).toBe("");
  });
});

import { describe, expect, it } from "vitest";
import { RefreshCoordinator, type RefreshOutcome } from "../src/server/refresh";

const tokens = (n: number): RefreshOutcome => ({
  ok: true,
  tokens: { accessToken: `a${n}`, refreshToken: `r${n}`, expiresInSeconds: 900, refreshExpiresInSeconds: 86400 },
});

function deferred() {
  let resolve!: (v: RefreshOutcome) => void;
  const promise = new Promise<RefreshOutcome>((r) => (resolve = r));
  return { promise, resolve };
}

describe("RefreshCoordinator (ADR-020: one refresh in flight per session)", () => {
  it("concurrent requests with the same token make ONE call and share its result", async () => {
    const pending = deferred();
    let calls = 0;
    const c = new RefreshCoordinator(() => {
      calls++;
      return pending.promise;
    });
    const all = Promise.all([c.refresh("rt"), c.refresh("rt"), c.refresh("rt")]);
    pending.resolve(tokens(1));
    const results = await all;
    expect(calls).toBe(1);
    expect(new Set(results.map((r) => (r.ok ? r.tokens.accessToken : "x")))).toEqual(new Set(["a1"]));
  });

  it("a request that arrives shortly AFTER the rotation still shares it - it never presents the rotated token", async () => {
    let now = 0;
    let calls = 0;
    const c = new RefreshCoordinator(async () => tokens(++calls), () => now, 10_000);
    await c.refresh("rt");
    now = 9_000;   // the browser sent this one before it received the new cookies
    const late = await c.refresh("rt");
    expect(calls).toBe(1);
    expect(late.ok && late.tokens.accessToken).toBe("a1");
  });

  it("after the share window the entry is gone (bounded by time)", async () => {
    let now = 0;
    let calls = 0;
    const c = new RefreshCoordinator(async () => tokens(++calls), () => now, 10_000);
    await c.refresh("rt");
    now = 20_000;
    await c.refresh("other");
    expect(c.size()).toBe(1);   // "rt" evicted, "other" kept
  });

  it("different sessions never share", async () => {
    let calls = 0;
    const c = new RefreshCoordinator(async () => tokens(++calls));
    const [a, b] = await Promise.all([c.refresh("session-a"), c.refresh("session-b")]);
    expect(calls).toBe(2);
    expect(a.ok && b.ok && a.tokens.accessToken !== b.tokens.accessToken).toBe(true);
  });

  it("a thrown call is a failed outcome, never an exception", async () => {
    const c = new RefreshCoordinator(async () => {
      throw new Error("ECONNREFUSED");
    });
    await expect(c.refresh("rt")).resolves.toEqual({ ok: false, status: 502 });
  });

  it("is bounded: a full map refuses new sessions instead of growing", async () => {
    const c = new RefreshCoordinator(async () => tokens(1), Date.now, 10_000, 2);
    await c.refresh("a");
    await c.refresh("b");
    await expect(c.refresh("c")).resolves.toEqual({ ok: false, status: 503 });
  });

  it("keys on a hash: the token itself is not kept as a key", async () => {
    const c = new RefreshCoordinator(async () => tokens(1));
    await c.refresh("secret-refresh-token");
    const keys = [...(c as unknown as { inFlight: Map<string, unknown> }).inFlight.keys()];
    expect(keys[0]).toMatch(/^[0-9a-f]{64}$/);
    expect(keys[0]).not.toContain("secret");
  });
});

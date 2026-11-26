import { describe, expect, it } from "vitest";
import { closeDelayMs, sanitizeActivity, sseEvent, StreamLimiter, streamKey } from "../src/server/sse";
import { SeenEvents } from "../src/lib/live";

const P = "11111111-1111-4111-8111-111111111111";
const valid = {
  eventId: "22222222-2222-4222-8222-222222222222",
  type: "IssueUpdated",
  issueId: "33333333-3333-4333-8333-333333333333",
  projectId: P,
  occurredAt: "2026-11-26T14:04:56.389403Z",
};

describe("sanitizeActivity (only ids reach the browser)", () => {
  it("keeps exactly the known fields", () => {
    expect(sanitizeActivity(JSON.stringify({ ...valid, title: "Payroll", extra: 1 }), P)).toEqual(valid);
  });
  it("drops another project's event, even if the upstream sent it", () => {
    expect(sanitizeActivity(JSON.stringify({ ...valid, projectId: "44444444-4444-4444-8444-444444444444" }), P)).toBeNull();
  });
  it.each([
    ["not json", "{"],
    ["an array", "[]"],
    ["a bad id", JSON.stringify({ ...valid, issueId: "../../x" })],
    ["text as a type", JSON.stringify({ ...valid, type: "<img src=x onerror=alert(1)>" })],
    ["a bad instant", JSON.stringify({ ...valid, occurredAt: "yesterday" })],
  ])("drops %s", (_, body) => {
    expect(sanitizeActivity(body, P)).toBeNull();
  });
});

describe("sseEvent (no frame injection)", () => {
  it("frames one event with JSON data", () => {
    expect(sseEvent("activity", { a: "x\ny" }, "id-1")).toBe('id: id-1\nevent: activity\ndata: {"a":"x\\ny"}\n\n');
  });
  it("strips newlines from the id and anything but letters from the name", () => {
    expect(sseEvent("act\nivity: x", 1, "a\nb")).toBe("id: ab\nevent: activityx\ndata: 1\n\n");
  });
});

describe("closeDelayMs (end streams before the token expires, ADR-031)", () => {
  it("closes 5 s before exp", () => {
    expect(closeDelayMs(1_000, 900_000)).toBe(95_000);
  });
  it("closes now when already (nearly) expired, never in the past", () => {
    expect(closeDelayMs(1_000, 999_000)).toBe(0);
  });
  it("has no deadline without an expiry", () => {
    expect(closeDelayMs(null, 0)).toBeNull();
  });
});

describe("StreamLimiter", () => {
  it("bounds streams per session and in total; releasing frees exactly one slot", () => {
    const limiter = new StreamLimiter(3, 2);
    const a1 = limiter.acquire("a");
    const a2 = limiter.acquire("a");
    expect(limiter.acquire("a")).toBeNull();          // per session
    const b1 = limiter.acquire("b");
    expect(limiter.acquire("c")).toBeNull();          // total
    a1!();
    a1!();                                            // idempotent
    expect(limiter.inUse()).toBe(2);
    expect(limiter.acquire("a")).not.toBeNull();
    expect(a2 && b1).toBeTruthy();
  });
});

describe("SeenEvents (at-least-once delivery)", () => {
  it("drops duplicates and forgets the oldest beyond its bound", () => {
    const seen = new SeenEvents(2);
    expect(seen.firstTime("a")).toBe(true);
    expect(seen.firstTime("a")).toBe(false);
    seen.firstTime("b");
    seen.firstTime("c");
    expect(seen.firstTime("a")).toBe(true);           // forgotten: bounded memory
  });
});

describe("streamKey (the per-browser stream budget survives a refresh)", () => {
  it("is the same before and after the refresh token rotates", () => {
    expect(streamKey("browser-1", "refresh-old")).toBe(streamKey("browser-1", "refresh-new"));
  });
  it("differs between browsers", () => {
    expect(streamKey("browser-1", "r")).not.toBe(streamKey("browser-2", "r"));
  });
  it("falls back to the refresh token for a session without a browser id", () => {
    expect(streamKey(undefined, "r1")).not.toBe(streamKey(undefined, "r2"));
    expect(streamKey(undefined, "r1")).toBe(streamKey(undefined, "r1"));
  });
  it("cannot collide between a browser id and a refresh token with the same text", () => {
    expect(streamKey("x", "y")).not.toBe(streamKey(undefined, "x"));
  });
});

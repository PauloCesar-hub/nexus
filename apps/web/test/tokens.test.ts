import { describe, expect, it } from "vitest";
import { clientAddress, jwtExpiry, needsRefresh, safeNext } from "../src/server/tokens";

const jwt = (payload: object) =>
  ["e30", Buffer.from(JSON.stringify(payload)).toString("base64url"), "sig"].join(".");

describe("jwtExpiry / needsRefresh", () => {
  it("reads exp without verifying (scheduling only)", () => {
    expect(jwtExpiry(jwt({ exp: 1_000 }))).toBe(1_000);
  });
  it("treats missing, malformed or exp-less tokens as needing a refresh", () => {
    for (const token of [undefined, "", "a.b", "a.!!!.c", jwt({ sub: "x" })]) {
      expect(needsRefresh(token, 0)).toBe(true);
    }
  });
  it("refreshes within the margin, not before", () => {
    expect(needsRefresh(jwt({ exp: 1_000 }), 969)).toBe(false);
    expect(needsRefresh(jwt({ exp: 1_000 }), 970)).toBe(true);
    expect(needsRefresh(jwt({ exp: 1_000 }), 2_000)).toBe(true);
  });
});

describe("safeNext (no open redirect after login)", () => {
  it("keeps same-site relative paths", () => {
    expect(safeNext("/projects/1?q=a")).toBe("/projects/1?q=a");
  });
  it("rejects repeated parameters and paths that normalize into redirects", () => {
    for (const candidate of [["/projects", "/login"], "/\t/example.invalid", "/\n/example.invalid",
                             "/projects/..//example.invalid", "/projects/\u0000x"]) {
      expect(safeNext(candidate)).toBe("/dashboard");
    }
  });
  it.each(["https://evil.example/", "//evil.example/", "/\\evil.example", "evil", "", null, undefined, "/" + "a".repeat(600)])(
    "refuses %s",
    (next) => {
      expect(safeNext(next)).toBe("/dashboard");
    },
  );
});

describe("clientAddress (ADR-056: forward ONE address, the one our server saw)", () => {
  it("takes the rightmost entry: what the client wrote before it is ignored", () => {
    expect(clientAddress("203.0.113.9, 198.51.100.7")).toBe("198.51.100.7");
    expect(clientAddress("::1")).toBe("::1");
  });
  it("drops anything that is not an IP literal", () => {
    expect(clientAddress("1.2.3.4, evil.example")).toBeNull();
    expect(clientAddress("1.2.3.4, 1.2.3.4\r\nX-Injected: 1")).toBeNull();
    expect(clientAddress(null)).toBeNull();
    expect(clientAddress("")).toBeNull();
  });
});

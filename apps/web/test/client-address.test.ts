import { describe, expect, it } from "vitest";
import { clientAddressFor } from "../server/client-address.mjs";

describe("clientAddressFor (ADR-057: what server.mjs writes into X-Forwarded-For)", () => {
  it("by default is the TCP peer, whatever the client wrote", () => {
    expect(clientAddressFor("198.51.100.7", "6.6.6.6", false)).toBe("198.51.100.7");
    expect(clientAddressFor("198.51.100.7", ["6.6.6.6", "7.7.7.7"], false)).toBe("198.51.100.7");
  });
  it("normalises IPv4-mapped IPv6 peers", () => {
    expect(clientAddressFor("::ffff:127.0.0.1", undefined, false)).toBe("127.0.0.1");
    expect(clientAddressFor("::1", undefined, false)).toBe("::1");
  });
  it("behind a proxy takes what the proxy appended (rightmost)", () => {
    expect(clientAddressFor("10.0.0.5", "6.6.6.6, 198.51.100.7", true)).toBe("198.51.100.7");
  });
  it("behind a proxy without the header has no client address", () => {
    expect(clientAddressFor("10.0.0.5", undefined, true)).toBeNull();
  });
  it("never passes anything but an IP literal", () => {
    expect(clientAddressFor("10.0.0.5", "1.2.3.4, evil\r\nX: y", true)).toBeNull();
    expect(clientAddressFor(undefined, undefined, false)).toBeNull();
  });
});

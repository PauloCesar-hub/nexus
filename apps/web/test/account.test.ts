import { beforeEach, describe, expect, it, vi } from "vitest";
import { requestReset } from "../src/app/forgot-password/actions";
import { register } from "../src/app/register/actions";
import { resetPassword } from "../src/app/reset-password/actions";
import { verifyEmail } from "../src/app/verify-email/actions";
import { tokenFromHash } from "../src/lib/accountToken";
import { isPublicPage } from "../src/server/tokens";

const { post, clearTokens } = vi.hoisted(() => ({ post: vi.fn(), clearTokens: vi.fn() }));
vi.mock("@/server/api", () => ({ nexusApi: () => ({ POST: post }) }));
vi.mock("@/server/session", () => ({ clearTokens, requestClientIp: () => Promise.resolve("192.0.2.1") }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error(path); } }));

const TOKEN = "aB3_-".repeat(8) + "xyz";   // 43 characters
const ok = (status: number) => ({ response: { ok: true, status } });
const refused = (status: number, error: string) => ({ response: { ok: false, status }, error: { error } });

function formOf(fields: Record<string, string>) {
  const form = new FormData();
  for (const [name, value] of Object.entries(fields)) form.set(name, value);
  return form;
}

beforeEach(() => {
  post.mockReset();
  clearTokens.mockReset();
});

describe("public pages", () => {
  it("are exact paths", () => {
    for (const path of ["/login", "/register", "/verify-email", "/forgot-password", "/reset-password"]) {
      expect(isPublicPage(path)).toBe(true);
    }
    for (const path of ["/", "/projects", "/account", "/login/x", "/reset-password/x", "/registerx", "/Login"]) {
      expect(isPublicPage(path)).toBe(false);
    }
  });
});

describe("the token in a link", () => {
  it("is read from the fragment only when well formed", () => {
    expect(tokenFromHash("#token=" + TOKEN)).toBe(TOKEN);
    for (const hash of ["", "#", "#token=", "#token=short", "#token=" + TOKEN + "x", "#other=" + TOKEN]) {
      expect(tokenFromHash(hash)).toBeNull();
    }
  });
});

describe("registering", () => {
  const fields = { email: " a@b.test ", displayName: "Ana", password: " pass word ", confirmation: " pass word " };

  it("sends the password exactly as typed, then goes to sign in", async () => {
    post.mockResolvedValue(ok(201));
    await expect(register({ error: null, email: "", displayName: "" }, formOf(fields)))
      .rejects.toThrow("/login?notice=registered");
    expect(post).toHaveBeenCalledWith("/auth/register", {
      body: { email: "a@b.test", displayName: "Ana", password: " pass word " },
    });
  });

  it("keeps the name and e-mail after an error, never the password", async () => {
    post.mockResolvedValue(refused(409, "email_already_in_use"));
    const state = await register({ error: null, email: "", displayName: "" }, formOf(fields));
    expect(state).toEqual({
      error: "An account with this e-mail already exists.", email: "a@b.test", displayName: "Ana",
    });
  });

  it("does not call the API when the passwords differ", async () => {
    const state = await register({ error: null, email: "", displayName: "" },
      formOf({ ...fields, confirmation: "other" }));
    expect(state.error).toContain("different");
    expect(post).not.toHaveBeenCalled();
  });
});

describe("forgotten password", () => {
  it("confirms on the API's 202 and reports a rate limit", async () => {
    post.mockResolvedValueOnce(ok(202)).mockResolvedValueOnce(refused(429, "rate_limited"));
    expect(await requestReset({ error: null, sent: false }, formOf({ email: "a@b.test" })))
      .toEqual({ error: null, sent: true });
    const limited = await requestReset({ error: null, sent: false }, formOf({ email: "a@b.test" }));
    expect(limited.sent).toBe(false);
    expect(limited.error).toContain("Too many");
  });
});

describe("resetting a password", () => {
  const fields = { token: TOKEN, password: "new-pass-1", confirmation: "new-pass-1" };

  it("drops this browser's session only after the API accepts", async () => {
    post.mockResolvedValueOnce(refused(400, "invalid_password"));
    expect((await resetPassword({ error: null }, formOf(fields))).error).toContain("not allowed");
    expect(clearTokens).not.toHaveBeenCalled();

    post.mockResolvedValueOnce(ok(204));
    await expect(resetPassword({ error: null }, formOf(fields))).rejects.toThrow("/login?notice=password-reset");
    expect(clearTokens).toHaveBeenCalledOnce();
    expect(post).toHaveBeenLastCalledWith("/auth/password/reset", { body: { token: TOKEN, newPassword: "new-pass-1" } });
  });

  it("does not send a malformed token", async () => {
    expect((await resetPassword({ error: null }, formOf({ ...fields, token: "" }))).error).toContain("invalid");
    expect(post).not.toHaveBeenCalled();
  });
});

describe("confirming an e-mail", () => {
  it("reports success only when the API accepts the token", async () => {
    post.mockResolvedValueOnce(refused(400, "invalid_token")).mockResolvedValueOnce(ok(204));
    expect((await verifyEmail({ error: null, verified: false }, formOf({ token: TOKEN }))).verified).toBe(false);
    expect(await verifyEmail({ error: null, verified: false }, formOf({ token: TOKEN })))
      .toEqual({ error: null, verified: true });
  });

  it("survives an unreachable API", async () => {
    post.mockRejectedValue(new Error("down"));
    expect((await verifyEmail({ error: null, verified: false }, formOf({ token: TOKEN }))).error).toBeTruthy();
  });
});

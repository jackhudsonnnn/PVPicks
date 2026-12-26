import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { forgetCsrf } from "@/lib/api-client";
import { json, user } from "@/test/api-fixtures";
import { currentUser, signOut, signUpWithGoogle } from "./api";

beforeEach(() => forgetCsrf());
afterEach(() => vi.unstubAllGlobals());

describe("session API", () => {
  it("sends the CSRF token with sign-up, verifies the session, then drops the rotated token", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json({ token: "login-token" }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(json(user));
    vi.stubGlobal("fetch", fetch);
    await expect(signUpWithGoogle("testuser", true, null)).resolves.toEqual({
      kind: "signedIn",
      user,
    });
    expect(fetch.mock.calls.map(([url]) => url)).toEqual([
      "/api/auth/csrf",
      "/api/auth/google/sign-up",
      "/api/me",
    ]);
    expect(fetch.mock.calls[1]?.[1]).toMatchObject({
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-CSRF-TOKEN": "login-token" },
      body: JSON.stringify({ username: "testuser", agreed: true }),
    });
  });

  it("sends the CSRF token to revoke the session", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json({ token: "logout-token" }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetch);
    await signOut();
    expect(fetch.mock.calls[1]?.[0]).toBe("/api/auth/logout");
    expect(fetch.mock.calls[1]?.[1]).toMatchObject({
      method: "POST",
      headers: { "X-CSRF-TOKEN": "logout-token" },
    });
  });

  it("reports a refused sign-up separately from an unverifiable new session", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json({ token: "login-token" }))
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
      // A refused sign-up rotates nothing, so the second one reuses the token.
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response(null, { status: 401 }));
    vi.stubGlobal("fetch", fetch);
    await expect(signUpWithGoogle("testuser", false, null)).rejects.toMatchObject({ status: 401 });
    await expect(signUpWithGoogle("testuser", true, null)).rejects.toThrow(
      "session could not be verified",
    );
  });

  it("distinguishes an absent session from service failure and invalid data", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
      .mockResolvedValueOnce(new Response(null, { status: 503 }))
      .mockResolvedValueOnce(json({ id: "invalid" }));
    vi.stubGlobal("fetch", fetch);
    await expect(currentUser()).resolves.toBeNull();
    await expect(currentUser()).rejects.toMatchObject({ status: 503 });
    await expect(currentUser()).rejects.toThrow("unexpected response");
  });
});

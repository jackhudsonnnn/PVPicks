import { fireEvent, screen } from "@testing-library/react";
import { vi } from "vitest";

/**
 * Signs in on the player form with the real sign-in code: the backend test hands each player's code over in
 * PVPICKS_TEST_CODES ("name:CODE,name:CODE"), as an admin would read it out at a party.
 */
export async function signInWithCode(username: string) {
  const code = (process.env["PVPICKS_TEST_CODES"] ?? "")
    .split(",")
    .map((pair) => pair.split(":"))
    .find(([name]) => name === username)?.[1];
  if (!code) throw new Error(`No sign-in code for ${username}`);
  fireEvent.change(await screen.findByLabelText("Username"), { target: { value: username } });
  fireEvent.change(screen.getByLabelText("Your code"), { target: { value: code } });
  fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
}

export function useIsolatedBackend() {
  const port = Number(process.env["PVPICKS_TEST_PORT"]);
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("Invalid test port");
  const nativeFetch = globalThis.fetch;
  const cookies = new Map<string, string>();
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    if (!input.startsWith("/api/")) throw new Error("Unexpected request URL");
    const headers = new Headers(init?.headers);
    headers.set("Origin", "http://127.0.0.1:8080");
    if (cookies.size) headers.set("Cookie", [...cookies.values()].join("; "));
    const response = await nativeFetch(`http://127.0.0.1:${port}${input.slice(4)}`, {
      ...init,
      headers,
    });
    for (const cookie of response.headers.getSetCookie()) {
      const pair = cookie.split(";", 1)[0];
      if (!pair || !pair.includes("=")) throw new Error("Invalid cookie");
      cookies.set(pair.slice(0, pair.indexOf("=")), pair);
    }
    return response;
  });
}

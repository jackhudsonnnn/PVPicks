import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { z } from "zod";
import { backendErrorMessage, forgetReads, read, request } from "./api-client";

vi.mock("./perf", () => ({ recordApiCall: vi.fn() }));

const fetchMock = vi.fn<typeof fetch>();
const sentTag = (call: number) =>
  new Headers(fetchMock.mock.calls[call]![1]?.headers).get("If-None-Match");
const schema = z.object({ n: z.number() });

beforeEach(() => {
  forgetReads();
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

describe("request revalidation", () => {
  it("sends the last ETag and reuses the remembered body on 304", async () => {
    fetchMock.mockResolvedValueOnce(
      new Response('{"n":1}', { status: 200, headers: { ETag: '"a"' } }),
    );
    expect(await read(await request("/me/bets"), schema)).toEqual({ n: 1 });
    expect(sentTag(0)).toBeNull();

    fetchMock.mockResolvedValueOnce(new Response(null, { status: 304 }));
    expect(await read(await request("/me/bets"), schema)).toEqual({ n: 1 });
    expect(sentTag(1)).toBe('"a"');
  });

  it("takes a changed body and its new ETag", async () => {
    fetchMock.mockResolvedValueOnce(
      new Response('{"n":1}', { status: 200, headers: { ETag: '"a"' } }),
    );
    await request("/me/bets");
    fetchMock.mockResolvedValueOnce(
      new Response('{"n":2}', { status: 200, headers: { ETag: '"b"' } }),
    );
    expect(await read(await request("/me/bets"), schema)).toEqual({ n: 2 });
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 304 }));
    await request("/me/bets");
    expect(sentTag(2)).toBe('"b"');
  });

  it("never revalidates writes, and forgets everything on sign-out", async () => {
    fetchMock.mockImplementation(
      async () => new Response('{"n":1}', { status: 200, headers: { ETag: '"a"' } }),
    );
    await request("/me/bets");
    await request("/me/bets", { method: "POST" });
    expect(sentTag(1)).toBeNull();
    forgetReads();
    await request("/me/bets");
    expect(sentTag(2)).toBeNull();
  });

  it("keeps the caller's own headers", async () => {
    fetchMock.mockImplementation(
      async () => new Response('{"n":1}', { status: 200, headers: { ETag: '"a"' } }),
    );
    await request("/me/bets");
    await request("/me/bets", { headers: { "X-Test": "1" } });
    expect(new Headers(fetchMock.mock.calls[1]![1]?.headers).get("X-Test")).toBe("1");
    expect(sentTag(1)).toBe('"a"');
  });
});

describe("error messages", () => {
  const failure = async (status: number, body: string) => {
    fetchMock.mockResolvedValueOnce(new Response(body, { status }));
    return request("/tables/x").catch((error: unknown) => error);
  };

  it("shows the server's message for every status, never its own wording", async () => {
    for (const status of [400, 403, 404, 409, 429, 500]) {
      const error = await failure(status, `{"code":"c","message":"Server says ${status}."}`);
      expect(backendErrorMessage(error)).toBe(`Server says ${status}.`);
    }
  });

  it("falls back to plain words only when no message came back", async () => {
    expect(backendErrorMessage(await failure(502, "<html>Bad gateway</html>"))).toMatch(/our side/);
    expect(backendErrorMessage(new TypeError("Failed to fetch"))).toMatch(/reach the server/);
  });
});

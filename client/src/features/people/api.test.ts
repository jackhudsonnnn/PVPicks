import { afterEach, describe, expect, it, vi } from "vitest";
import { json, table, user } from "@/test/api-fixtures";
import { getProfile } from "./api";

afterEach(() => vi.unstubAllGlobals());

describe("profiles API", () => {
  it("reads live and deleted profiles, rejects mismatches and propagates lookup errors", async () => {
    const deleted = { id: table.id, displayName: "Deleted user", deleted: true };
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json(user))
      .mockResolvedValueOnce(json(deleted))
      .mockResolvedValueOnce(json(user))
      .mockResolvedValueOnce(json({ ...deleted, deleted: false }))
      .mockResolvedValueOnce(new Response(null, { status: 404 }));
    vi.stubGlobal("fetch", fetch);
    const { role: _role, ...profile } = user;
    await expect(getProfile(user.id)).resolves.toEqual(profile);
    await expect(getProfile(table.id)).resolves.toEqual(deleted);
    expect(fetch.mock.calls[0]?.[0]).toBe(`/api/users/${user.id}`);
    await expect(getProfile(table.id)).rejects.toThrow("unexpected response");
    await expect(getProfile(table.id)).rejects.toThrow("unexpected response");
    await expect(getProfile(table.id)).rejects.toMatchObject({ status: 404 });
    await expect(getProfile("../auth/logout")).rejects.toMatchObject({ status: 404 });
    expect(fetch).toHaveBeenCalledTimes(5);
  });

  it("loads profiles asked for together in one request, leaving out people it can't show", async () => {
    const [a, b, hidden] = [
      "123e4567-e89b-42d3-a456-426614174101",
      "123e4567-e89b-42d3-a456-426614174102",
      "123e4567-e89b-42d3-a456-426614174103",
    ];
    const fetch = vi.fn().mockResolvedValueOnce(
      json({
        items: [
          { id: a, username: "ana", hue: 1 },
          { id: b, displayName: "Deleted user", deleted: true },
        ],
      }),
    );
    vi.stubGlobal("fetch", fetch);
    const results = Promise.allSettled([
      getProfile(a),
      getProfile(b),
      getProfile(hidden),
      getProfile(a),
    ]);
    const [first, second, third, again] = await results;
    expect(fetch).toHaveBeenCalledOnce();
    expect(fetch.mock.calls[0]?.[0]).toBe(`/api/profiles?ids=${a},${b},${hidden}`);
    expect(first).toEqual({ status: "fulfilled", value: { id: a, username: "ana", hue: 1 } });
    expect(again).toEqual(first);
    expect(second).toMatchObject({ status: "fulfilled", value: { deleted: true } });
    expect(third).toMatchObject({ status: "rejected", reason: { status: 404 } });
  });

  it("fails every lookup in a batch the server refuses", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValueOnce(new Response(null, { status: 401 })));
    const results = await Promise.allSettled([getProfile(user.id), getProfile(table.id)]);
    expect(results.map((result) => result.status)).toEqual(["rejected", "rejected"]);
    expect(results[0]).toMatchObject({ reason: { status: 401 } });
  });
});

import { act, renderHook } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { z } from "zod";
import { BackendError } from "./api-client";
import { useRetryableMutation } from "./mutation";

const { toast } = vi.hoisted(() => ({
  toast: Object.assign(vi.fn(), { success: vi.fn(), error: vi.fn() }),
}));
vi.mock("sonner", () => ({ toast }));

type Call = { intent: string; key: string; resolve: () => void; reject: (error: unknown) => void };
let calls: Call[];
let refreshed: (() => void)[];
const onNotDone = vi.fn();

function useActions() {
  return useRetryableMutation<string>({
    storageKey: "test-action",
    intentSchema: z.string(),
    execute: (intent, key) =>
      new Promise<void>((resolve, reject) => calls.push({ intent, key, resolve, reject })),
    refresh: () => new Promise<void>((resolve) => refreshed.push(resolve)),
    checkDescription: "the test",
    lineUp: (intent) => !intent.startsWith("once"),
    onNotDone,
  });
}

const refusal = (status: number) => new BackendError("x", status, "x", "No.");

beforeEach(() => {
  localStorage.clear();
  vi.clearAllMocks();
  calls = [];
  refreshed = [];
});

describe("useRetryableMutation", () => {
  it("sends one at a time in order, and shows each until the screen has the answer", async () => {
    const { result } = renderHook(useActions);
    act(() => {
      result.current.start("a");
      result.current.start("b");
    });
    expect(result.current.sending).toEqual(["a", "b"]);
    expect(result.current.busy).toBe(true);
    expect(result.current.blocked).toBe(false);
    expect(calls.map((call) => call.intent)).toEqual(["a"]);
    await act(async () => calls[0]!.resolve());
    expect(calls.map((call) => call.intent)).toEqual(["a", "b"]);
    expect(calls[1]!.key).not.toBe(calls[0]!.key);
    // Accepted, but the refreshed data isn't in yet.
    expect(result.current.sending).toEqual(["a", "b"]);
    await act(async () => refreshed[0]!());
    expect(result.current.sending).toEqual(["b"]);
    await act(async () => calls[1]!.resolve());
    await act(async () => refreshed[1]!());
    expect(result.current.sending).toEqual([]);
    expect(result.current.busy).toBe(false);
    expect(localStorage.getItem("test-action")).toBeNull();
  });

  it("ignores a second tap on what mustn't happen twice", async () => {
    const { result } = renderHook(useActions);
    act(() => {
      result.current.start("once");
      result.current.start("once");
    });
    await act(async () => calls[0]!.resolve());
    expect(calls).toHaveLength(1);
  });

  it("takes back only the refused one", async () => {
    const { result } = renderHook(useActions);
    act(() => {
      result.current.start("a");
      result.current.start("b");
    });
    await act(async () => calls[0]!.reject(refusal(409)));
    expect(toast.error).toHaveBeenCalledWith("No.");
    expect(onNotDone.mock.calls).toEqual([["a"]]);
    expect(result.current.sending).toEqual(["b"]);
    expect(calls.map((call) => call.intent)).toEqual(["a", "b"]);
  });

  it("drops what's lined up behind a limit, with one message", async () => {
    const { result } = renderHook(useActions);
    act(() => ["a", "b", "c"].forEach((intent) => result.current.start(intent)));
    await act(async () => calls[0]!.reject(refusal(429)));
    expect(calls).toHaveLength(1);
    expect(toast.error).toHaveBeenCalledTimes(1);
    expect(onNotDone.mock.calls).toEqual([["a"], ["b"], ["c"]]);
    expect(result.current.sending).toEqual([]);
    expect(result.current.busy).toBe(false);
    expect(result.current.blocked).toBe(false);
  });

  it("stops at an unknown outcome, says so, and retries it with the same key", async () => {
    const { result } = renderHook(useActions);
    act(() => {
      result.current.start("a");
      result.current.start("b");
    });
    await act(async () => calls[0]!.reject(new TypeError("offline")));
    expect(result.current.blocked).toBe(true);
    expect(result.current.sending).toEqual([]);
    expect(result.current.message).toMatch(/unknown.*What you did after it wasn't saved\./);
    expect(onNotDone.mock.calls).toEqual([["b"]]);
    act(() => result.current.start("c"));
    expect(calls).toHaveLength(1);
    act(() => result.current.retry());
    expect(calls[1]).toMatchObject({ intent: "a", key: calls[0]!.key });
    await act(async () => calls[1]!.resolve());
    expect(result.current.blocked).toBe(false);
  });

  it("goes on after you leave the screen, and the next one waits instead of calling it unknown", async () => {
    const first = renderHook(useActions);
    act(() => {
      first.result.current.start("a");
      first.result.current.start("b");
    });
    first.unmount();
    const next = renderHook(useActions);
    expect(next.result.current.busy).toBe(true);
    await act(async () => calls[0]!.resolve());
    expect(calls.map((call) => call.intent)).toEqual(["a", "b"]);
    expect(next.result.current.busy).toBe(true);
    await act(async () => calls[1]!.resolve());
    expect(next.result.current.busy).toBe(false);
    expect(next.result.current.blocked).toBe(false);
    act(() => next.result.current.start("c"));
    expect(calls).toHaveLength(3);
  });
});

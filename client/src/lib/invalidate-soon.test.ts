import { describe, expect, it, vi } from "vitest";
import { KeyedThrottle } from "./invalidate-soon";

function setup() {
  const due: (() => void)[] = [];
  const throttle = new KeyedThrottle(1000, (run) => void due.push(run));
  /** Ends the current window. */
  const tick = () => due.shift()!();
  return { throttle, due, tick };
}

describe("KeyedThrottle", () => {
  it("runs a burst once at its start and once after it", () => {
    const { throttle, due, tick } = setup();
    const task = vi.fn();
    for (let i = 0; i < 50; i++) throttle.run("my-bets", task);
    expect(task).toHaveBeenCalledOnce();
    tick();
    expect(task).toHaveBeenCalledTimes(2);
    tick();
    expect(task).toHaveBeenCalledTimes(2);
    expect(due).toHaveLength(0);
  });

  it("runs a quiet key at once every time", () => {
    const { throttle, tick } = setup();
    const task = vi.fn();
    throttle.run("my-bets", task);
    tick();
    throttle.run("my-bets", task);
    expect(task).toHaveBeenCalledTimes(2);
  });

  it("keeps each key's window separate", () => {
    const { throttle } = setup();
    const bets = vi.fn();
    const chat = vi.fn();
    throttle.run("my-bets", bets);
    throttle.run("chat-previews", chat);
    expect(bets).toHaveBeenCalledOnce();
    expect(chat).toHaveBeenCalledOnce();
  });
});

import { act, renderHook } from "@testing-library/react";
import { beforeEach, describe, expect, it } from "vitest";
import { bet as baseBet, user } from "@/test/api-fixtures";
import type { Bet } from "@/features/bets/api";
import { feltInterest, onlyWatching, useFeltFocus } from "./felt-focus";

const tableId = "123e4567-e89b-42d3-a456-426614174100";
const other = "123e4567-e89b-42d3-a456-426614174009";
let n = 0;
/** A bet created `n` seconds in; the deck is newest first. */
const make = (proposerId = other, status: Bet["status"] = "ACTIVE"): Bet => {
  n += 1;
  return {
    ...(baseBet as Bet),
    id: `123e4567-e89b-42d3-a456-4266141742${String(n).padStart(2, "0")}`,
    proposerId,
    status,
    createdAt: new Date(Date.UTC(2026, 11, 8, 12, 0, n)).toISOString(),
  };
};

function felt(deck: Bet[], loaded = true) {
  return renderHook(
    ({ deck, loaded }: { deck: Bet[]; loaded: boolean }) =>
      useFeltFocus(tableId, user.id, deck, loaded),
    { initialProps: { deck, loaded } },
  );
}

beforeEach(() => localStorage.clear());

describe("the felt's focus", () => {
  it("shows nothing with no bets, and the one bet when there's one", () => {
    const view = felt([]);
    expect(view.result.current.focused).toBeUndefined();
    const only = make();
    view.rerender({ deck: [only], loaded: true });
    expect(view.result.current.focused?.id).toBe(only.id);
  });

  it("stays on its bet when someone else proposes a newer one", () => {
    const first = make();
    const view = felt([first]);
    const newer = make();
    view.rerender({ deck: [newer, first], loaded: true });
    expect(view.result.current.focused?.id).toBe(first.id);
  });

  it("brings a bet you propose to the felt", () => {
    const first = make();
    const second = make();
    const view = felt([second, first]);
    act(() => view.result.current.setFocusId(first.id));
    const yours = make(user.id);
    view.rerender({ deck: [yours, second, first], loaded: true });
    expect(view.result.current.focused?.id).toBe(yours.id);
  });

  it("goes back to the start when its bet leaves the felt", () => {
    const first = make();
    const second = make();
    const view = felt([second, first]);
    act(() => view.result.current.setFocusId(first.id));
    expect(view.result.current.focused?.id).toBe(first.id);
    view.rerender({ deck: [second], loaded: true });
    expect(view.result.current.focused?.id).toBe(second.id);
    expect(view.result.current.focusId).toBe(second.id);
  });

  it("remembers the bet you were on for when you come back, unless it has finished", () => {
    const first = make();
    const second = make();
    const view = felt([second, first]);
    act(() => view.result.current.setFocusId(first.id));
    view.unmount();
    // Back on the page: the remembered bet, once the bets are read.
    const back = felt([], false);
    back.rerender({ deck: [second, first], loaded: true });
    expect(back.result.current.focused?.id).toBe(first.id);
    back.unmount();
    // It resolved meanwhile (still in its result beat): the start instead.
    const done = { ...first, status: "SETTLED" as const };
    const later = felt([second, done]);
    expect(later.result.current.focused?.id).toBe(second.id);
  });

  it("starts on what concerns you, not a newer bet you're only watching", () => {
    const watched = (status: Bet["status"] = "PENDING") => ({
      ...make(other, status),
      participantIds: [other],
      viewerCanJoin: false,
      viewerCanCall: false,
    });
    const mine = make();
    const newerWatched = watched();
    expect(felt([newerWatched, mine]).result.current.focused?.id).toBe(mine.id);

    // Something to join beats one you're in, even an older one (a fresh visit: nothing remembered).
    localStorage.clear();
    const joinable = { ...watched("ACTIVE"), viewerCanJoin: true };
    expect(felt([newerWatched, mine, joinable]).result.current.focused?.id).toBe(joinable.id);

    // Only watching everything: the newest.
    localStorage.clear();
    const older = watched();
    expect(felt([newerWatched, older]).result.current.focused?.id).toBe(newerWatched.id);
  });

  it("ranks a result you can call above watching, and dims only what you're watching", () => {
    const callable = {
      ...make(),
      participantIds: [other],
      viewerCanCall: true,
      status: "PENDING" as const,
    };
    const watching = { ...callable, viewerCanCall: false };
    expect(feltInterest(callable, user.id)).toBe(2);
    expect(feltInterest(watching, user.id)).toBe(3);
    expect(onlyWatching(watching, user.id)).toBe(true);
    expect(onlyWatching(callable, user.id)).toBe(false);
    expect(onlyWatching({ ...watching, status: "ACTIVE" }, user.id)).toBe(false);
  });
});

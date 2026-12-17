import { useEffect, useRef, useState } from "react";
import type { Bet } from "@/features/bets";
import { readJson, recordSchema, writeJson } from "@/lib/storage";

/** Each table's bet on the felt, saved per account on this device: `{ [tableId]: betId }`. */
const storageKey = (userId: string) => `p2picks.felt-focus.${userId}`;

const isLive = (bet: Bet) => bet.status === "ACTIVE" || bet.status === "PENDING";

/**
 * How much a bet on the felt concerns you, lowest first (owner decision, 2026-12-14), from what the server says: 0 open
 * and you can join it, 1 you're in it, 2 you can call its result, 3 you're only watching. Pending bets you're only
 * watching stay on the table (others call them, and watching is half the fun); they just don't take your felt.
 */
export function feltInterest(bet: Bet, userId: string) {
  if (bet.status === "ACTIVE" && bet.viewerCanJoin) return 0;
  if (bet.participantIds.includes(userId)) return 1;
  if (bet.viewerCanCall) return 2;
  return 3;
}

/** A locked bet you're not in and can't call: its rail chip is dimmed, so yours stand out. */
export function onlyWatching(bet: Bet, userId: string) {
  return bet.status === "PENDING" && feltInterest(bet, userId) === 3;
}

/** The rail search's groups, in order (owner decision, 2026-12-14). */
export const SEARCH_GROUPS = [
  { id: "open", label: "Open" },
  { id: "yours", label: "Yours" },
  { id: "watching", label: "Watching" },
] as const;

/**
 * A live bet's search group: open ones you can join or are in first (their clock is running), then locked ones you're
 * in or can call, then the ones you're only watching.
 */
export function searchGroup(bet: Bet, userId: string): (typeof SEARCH_GROUPS)[number]["id"] {
  const interest = feltInterest(bet, userId);
  if (bet.status === "ACTIVE" && interest <= 1) return "open";
  return interest <= 2 ? "yours" : "watching";
}

/** Where the felt starts: the newest of the bets that concern you most (the deck is newest first). */
export function feltStart(deck: Bet[], userId: string) {
  let start: Bet | undefined;
  for (const bet of deck) {
    if (!start || feltInterest(bet, userId) < feltInterest(start, userId)) start = bet;
  }
  return start;
}

/**
 * Which bet the felt shows, kept steady (owner decision, 2026-12-08): the rail is newest first and never reorders,
 * and the felt stays on its bet while others come and go.
 *
 * - With no bets nothing is focused; with one, that one (everyone sees it).
 * - The bet you were on is remembered when you leave the page and shown again when you come back, if it's still open
 *   or live.
 * - A bet you propose (from any device) is brought to the felt; it's the newest, so it's at the start of the rail.
 * - Anything else (it washed or resolved and its result beat ended, or it was never there): `feltStart`, the newest
 *   bet you can join, else one you're in, else one you can call, else the newest.
 *
 * `deck` is the felt's bets, newest first (`openBets`); `loaded` once the table's bets have been read.
 */
export function useFeltFocus(tableId: string, userId: string, deck: Bet[], loaded: boolean) {
  const [focusId, setFocusId] = useState<string | undefined>(() => {
    const saved = readJson(storageKey(userId), recordSchema, {})[tableId];
    return typeof saved === "string" ? saved : undefined;
  });
  // The bets seen so far, to spot new ones you proposed; null until the first read.
  const known = useRef<Set<string> | null>(null);
  const focused = deck.find((bet) => bet.id === focusId) ?? feltStart(deck, userId);

  useEffect(() => {
    if (!loaded) return;
    if (known.current === null) {
      known.current = new Set(deck.map((bet) => bet.id));
      // Coming back: the remembered bet only if it's still open or live.
      const saved = deck.find((bet) => bet.id === focusId);
      if (saved && !isLive(saved)) {
        setFocusId(feltStart(deck, userId)?.id);
        return;
      }
    } else {
      const yours = deck.find((bet) => !known.current!.has(bet.id) && bet.proposerId === userId);
      for (const bet of deck) known.current.add(bet.id);
      if (yours) {
        setFocusId(yours.id);
        return;
      }
    }
    // Pin what's shown, so a new bet from someone else doesn't take the felt; a bet that left goes to `feltStart`.
    if (focused?.id !== focusId) setFocusId(focused?.id);
  }, [loaded, deck, focusId, focused?.id, userId]);

  useEffect(() => {
    if (!loaded) return;
    const all = readJson(storageKey(userId), recordSchema, {});
    if (all[tableId] === focusId) return;
    const next = { ...all };
    if (focusId) next[tableId] = focusId;
    else delete next[tableId];
    writeJson(storageKey(userId), next);
  }, [loaded, focusId, tableId, userId]);

  return { focused, focusId, setFocusId };
}

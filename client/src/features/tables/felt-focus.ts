import { useEffect, useRef, useState } from "react";
import type { Bet } from "@/features/bets";
import { isRecord, readJson, writeJson } from "@/lib/storage";

/** Each table's bet on the felt, saved per account on this device: `{ [tableId]: betId }`. */
const storageKey = (userId: string) => `p2picks.felt-focus.${userId}`;

const isLive = (bet: Bet) => bet.status === "ACTIVE" || bet.status === "PENDING";

/**
 * Which bet the felt shows, kept steady (owner decision, 2026-12-08): the rail is newest first and never reorders,
 * and the felt stays on its bet while others come and go.
 *
 * - With no bets nothing is focused; with one, that one (everyone sees it).
 * - The bet you were on is remembered when you leave the page and shown again when you come back, if it's still open
 *   or live.
 * - A bet you propose (from any device) is brought to the felt; it's the newest, so it's at the start of the rail.
 * - Anything else (it washed or resolved and its result beat ended, or it was never there): the start of the rail.
 *
 * `deck` is the felt's bets, newest first (`openBets`); `loaded` once the table's bets have been read.
 */
export function useFeltFocus(tableId: string, userId: string, deck: Bet[], loaded: boolean) {
  const [focusId, setFocusId] = useState<string | undefined>(() => {
    const saved = readJson<Record<string, unknown>>(storageKey(userId), {}, isRecord)[tableId];
    return typeof saved === "string" ? saved : undefined;
  });
  // The bets seen so far, to spot new ones you proposed; null until the first read.
  const known = useRef<Set<string> | null>(null);
  const focused = deck.find((bet) => bet.id === focusId) ?? deck[0];

  useEffect(() => {
    if (!loaded) return;
    if (known.current === null) {
      known.current = new Set(deck.map((bet) => bet.id));
      // Coming back: the remembered bet only if it's still open or live.
      const saved = deck.find((bet) => bet.id === focusId);
      if (saved && !isLive(saved)) {
        setFocusId(deck[0]?.id);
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
    // Pin what's shown, so a new bet from someone else doesn't take the felt; a bet that left goes to the start.
    if (focused?.id !== focusId) setFocusId(focused?.id);
  }, [loaded, deck, focusId, focused?.id, userId]);

  useEffect(() => {
    if (!loaded) return;
    const all = readJson<Record<string, unknown>>(storageKey(userId), {}, isRecord);
    if (all[tableId] === focusId) return;
    const next = { ...all };
    if (focusId) next[tableId] = focusId;
    else delete next[tableId];
    writeJson(storageKey(userId), next);
  }, [loaded, focusId, tableId, userId]);

  return { focused, focusId, setFocusId };
}

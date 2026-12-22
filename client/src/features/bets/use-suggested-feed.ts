import { useCallback, useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { backendErrorMessage } from "@/lib/api-client";
import { userKey } from "@/lib/query-keys";
import { expireIfUnauthorized } from "@/lib/session-expiry";
import { useUser } from "@/features/people";
import { executeBetAction, type BetIntent } from "./actions";
import {
  nextSuggestedBets,
  reportSuggestedBetsSeen,
  type SuggestedBet,
  type SuggestedBetsFilters,
  type SuggestedBetsPage,
} from "./api";

/** How long a sent suggestion waits before it's proposed, so Undo can take it back (owner decision, 2026-12-21). */
export const UNDO_MS = 5_000;
/** How often the time tickets spent on screen goes to the server (the next page also sends it first). */
export const SEEN_FLUSH_MS = 5_000;
/** The server's caps on one seen report: tickets a call, and time a ticket. */
const SEEN_BATCH = 50;
const SEEN_MAX_MS = 600_000;

/** A sent suggestion: waiting out its Undo time, on its way to the server, or proposed. */
export type SendState = "waiting" | "sending" | "sent";

interface FeedState {
  session: string;
  items: SuggestedBet[];
  more: boolean;
  note: string | null;
  canSend: boolean;
  choices: SuggestedBetsPage["filters"];
  loading: boolean;
  error: string | null;
}

const EMPTY_CHOICES: SuggestedBetsPage["filters"] = { leagues: [], games: [], modes: [] };

function fresh(): FeedState {
  return {
    session: crypto.randomUUID(),
    items: [],
    more: true,
    note: null,
    canSend: true,
    choices: EMPTY_CHOICES,
    loading: false,
    error: null,
  };
}

interface Seen {
  /** Time on screen before the current stretch. */
  totalMs: number;
  /** When the current stretch on screen started; null while it's off screen. */
  since: number | null;
  /** The most already reported (the server keeps the larger of two reports). */
  reportedMs: number;
}

/**
 * The table's suggested bets in the Propose sheet (For you): its pages for one feed session, its filters, how long each
 * ticket was on screen, and the sends. The server picks and orders the bets; this only asks for the next page, says
 * what was seen, and proposes what's sent.
 *
 * `active` is the sheet being open with the feed offered. Each opening is a new feed session with the filters back to
 * Any (owner decision, 2026-12-21); so is each filter change. A send waits `UNDO_MS` with an Undo in its toast, then
 * proposes the bet with its own retry key: the server refuses a second send of the same suggestion, so a retry after a
 * lost answer can't post it twice. Sends carry on after the sheet closes.
 */
export function useSuggestedFeed({
  tableId,
  tableName,
  active,
}: {
  tableId: string;
  tableName: string;
  active: boolean;
}) {
  const user = useUser();
  const queryClient = useQueryClient();
  const [state, setState] = useState<FeedState>(fresh);
  const [filters, setFilters] = useState<SuggestedBetsFilters>({});
  const [sends, setSends] = useState<ReadonlyMap<string, SendState>>(new Map());
  // Read by callbacks that outlive a render: the current session and filters, and whether a page is on its way.
  const current = useRef({ state, filters });
  current.current = { state, filters };
  const loading = useRef(false);
  const seen = useRef(new Map<string, Seen>());
  const onScreen = useRef(new Set<string>());
  const timers = useRef(new Map<string, ReturnType<typeof setTimeout>>());

  /** Sends the time on screen that the server doesn't have yet. Never throws: a lost report only costs a hint. */
  const flushSeen = useCallback(async () => {
    const now = Date.now();
    const batch: { suggestionId: string; seenMs: number }[] = [];
    for (const [id, entry] of seen.current) {
      const ms = Math.min(
        SEEN_MAX_MS,
        Math.round(entry.totalMs + (entry.since === null ? 0 : now - entry.since)),
      );
      if (ms > entry.reportedMs) batch.push({ suggestionId: id, seenMs: ms });
      if (batch.length === SEEN_BATCH) break;
    }
    if (batch.length === 0) return;
    try {
      await reportSuggestedBetsSeen(tableId, batch);
      for (const { suggestionId, seenMs } of batch) {
        const entry = seen.current.get(suggestionId);
        if (entry) entry.reportedMs = Math.max(entry.reportedMs, seenMs);
      }
    } catch (error) {
      expireIfUnauthorized(error);
    }
  }, [tableId]);

  const loadMore = useCallback(async () => {
    const { state: feed, filters: wanted } = current.current;
    if (loading.current || !feed.more) return;
    loading.current = true;
    setState((s) => (s.session === feed.session ? { ...s, loading: true, error: null } : s));
    // The quick skips so far shape the next page, so they go first.
    await flushSeen();
    try {
      const page = await nextSuggestedBets(tableId, feed.session, wanted);
      setState((s) =>
        s.session !== feed.session
          ? s
          : {
              ...s,
              items: [...s.items, ...page.items],
              more: page.more,
              note: page.note,
              canSend: page.canSend,
              choices: page.filters,
              loading: false,
            },
      );
    } catch (error) {
      if (!expireIfUnauthorized(error))
        setState((s) =>
          s.session === feed.session
            ? { ...s, loading: false, error: backendErrorMessage(error) }
            : s,
        );
    } finally {
      loading.current = false;
    }
  }, [tableId, flushSeen]);

  /** Starts a new feed session (the sheet opened, or a filter changed) and loads its first page. */
  const restart = useCallback(
    (next: SuggestedBetsFilters) => {
      void flushSeen();
      seen.current.clear();
      onScreen.current.clear();
      const feed = fresh();
      current.current = { state: feed, filters: next };
      loading.current = false;
      setState(feed);
      setFilters(next);
      void loadMore();
    },
    [flushSeen, loadMore],
  );

  // Each opening starts over with the filters at Any; closing sends what was seen.
  useEffect(() => {
    if (active) restart({});
    else void flushSeen();
  }, [active, restart, flushSeen]);

  // While open: the time on screen goes out every few seconds, and counts only while the page is in view.
  useEffect(() => {
    if (!active) return;
    const every = setInterval(() => void flushSeen(), SEEN_FLUSH_MS);
    function visibility() {
      const now = Date.now();
      for (const id of onScreen.current) {
        const entry = seen.current.get(id);
        if (!entry) continue;
        if (document.visibilityState === "visible") entry.since ??= now;
        else if (entry.since !== null) {
          entry.totalMs += now - entry.since;
          entry.since = null;
        }
      }
      if (document.visibilityState === "hidden") void flushSeen();
    }
    document.addEventListener("visibilitychange", visibility);
    return () => {
      clearInterval(every);
      document.removeEventListener("visibilitychange", visibility);
    };
  }, [active, flushSeen]);

  // Leaving the table page sends what was seen (sends already waiting still go out).
  useEffect(() => () => void flushSeen(), [flushSeen]);

  /** A ticket came on screen (most of it showing) or left it. */
  const setOnScreen = useCallback((id: string, showing: boolean) => {
    const now = Date.now();
    const entry = seen.current.get(id) ?? { totalMs: 0, since: null, reportedMs: 0 };
    seen.current.set(id, entry);
    if (showing) {
      onScreen.current.add(id);
      if (document.visibilityState === "visible") entry.since ??= now;
    } else {
      onScreen.current.delete(id);
      if (entry.since !== null) {
        entry.totalMs += now - entry.since;
        entry.since = null;
      }
    }
  }, []);

  const mark = useCallback((id: string, next: SendState | null) => {
    setSends((all) => {
      const copy = new Map(all);
      if (next === null) copy.delete(id);
      else copy.set(id, next);
      return copy;
    });
  }, []);

  const undo = useCallback(
    (id: string) => {
      const timer = timers.current.get(id);
      if (timer === undefined) return;
      clearTimeout(timer);
      timers.current.delete(id);
      mark(id, null);
    },
    [mark],
  );

  /** Sends a suggested bet to the table once its Undo time is up. */
  const send = useCallback(
    (id: string, intent: BetIntent) => {
      if (timers.current.has(id)) return;
      mark(id, "waiting");
      toast(`Sent to ${tableName}.`, {
        id: `suggested-send-${id}`,
        duration: UNDO_MS,
        action: { label: "Undo", onClick: () => undo(id) },
      });
      const timer = setTimeout(() => {
        timers.current.delete(id);
        mark(id, "sending");
        executeBetAction(user.id, intent, crypto.randomUUID())
          .then(() => {
            mark(id, "sent");
            void queryClient.invalidateQueries({ queryKey: userKey(user.id) });
          })
          .catch((error: unknown) => {
            // Refused (or no answer): the ticket comes back with the reason. Sending it again is safe either way.
            mark(id, null);
            if (!expireIfUnauthorized(error)) toast.error(backendErrorMessage(error));
          });
      }, UNDO_MS);
      timers.current.set(id, timer);
    },
    [mark, undo, tableName, user.id, queryClient],
  );

  return {
    items: state.items,
    more: state.more,
    note: state.note,
    canSend: state.canSend,
    choices: state.choices,
    loading: state.loading,
    error: state.error,
    /** Whether the first page has come back for this session. */
    loaded: !state.more || state.items.length > 0 || state.note !== null,
    filters,
    setFilter: (name: keyof SuggestedBetsFilters, value: string | null) => {
      const next = { ...filters };
      if (value === null) delete next[name];
      else next[name] = value;
      restart(next);
    },
    loadMore,
    setOnScreen,
    sends,
    send,
    undo,
  };
}

export type SuggestedFeed = ReturnType<typeof useSuggestedFeed>;

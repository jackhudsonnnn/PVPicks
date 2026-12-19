import {
  Client,
  ReconnectionTimeMode,
  type StompConfig,
  type StompSubscription,
} from "@stomp/stompjs";
import { z } from "zod";
import { csrf, forgetCsrf } from "./api-client";

/**
 * Realtime invalidations (backend/api/realtime.schema.json). They only say what changed; views refetch the
 * authoritative HTTP data. Delivery is best effort, so every (re)connect also refetches.
 */
const invalidationSchema = z.object({
  eventId: z.guid(),
  type: z.enum([
    "bet.changed",
    "bets.changed",
    "chat.changed",
    "table.changed",
    "tables.changed",
    "invitations.changed",
    "profile.changed",
    "settlements.changed",
    "ticker.changed",
    "game.changed",
  ]),
  schemaVersion: z.literal(1),
  occurredAt: z.string(),
  tableId: z.guid().optional(),
  resourceId: z.guid().optional(),
  /** game.changed only: the game whose scores, stats or plays changed. */
  gameId: z.string().min(1).optional(),
});

export type Invalidation = z.infer<typeof invalidationSchema>;
export type RealtimeStatus = "connecting" | "live";
type Listener = (event: Invalidation) => void;
type Feed = { listeners: Set<Listener>; subscription: StompSubscription | null };

export const tableViewFeed = (tableId: string) => `/user/queue/tables/${tableId}`;
export const tableBetsFeed = (tableId: string) => `/user/queue/tables/${tableId}/bets`;
export const tableChatFeed = (tableId: string) => `/user/queue/tables/${tableId}/chat`;
export const settlementsFeed = "/user/queue/settlements";
/** Your table list, invitations and the profiles of people you share a table or receipt with. */
export const personalFeed = "/user/queue/me";
/**
 * Sports scores, the same for every signed-in player: `ticker.changed` (refetch the ticker) and `game.changed` (one
 * game's scores, stats or plays changed: views following that game refetch).
 */
export const tickerFeed = "/user/queue/ticker";

const recentLimit = 200;
/** A connection that ends sooner than this after CONNECTED counts as a quick drop. */
const stableAfterMs = 30_000;
const maxBackoffMs = 30_000;

/**
 * Extra wait before the next connect after `quickDrops` connections in a row ended soon after connecting. The STOMP
 * client resets its own backoff on every CONNECTED, so a server that accepts the connect and then refuses a
 * subscription would otherwise be retried every second, each retry refetching every view. One drop (a deploy, a
 * network blip) reconnects at once; repeated drops wait 2, 4, 8… seconds, up to 30.
 */
export function quickDropBackoff(quickDrops: number): number {
  return quickDrops < 2 ? 0 : Math.min(1000 * 2 ** (quickDrops - 1), maxBackoffMs);
}

export class RealtimeConnection {
  private readonly client: Client;
  private readonly feeds = new Map<string, Feed>();
  private readonly recent = new Set<string>();
  private readonly statusListeners = new Set<() => void>();
  private currentStatus: RealtimeStatus = "connecting";
  private connectedAt: number | null = null;
  private quickDrops = 0;
  /** When the server's last ERROR said a retry may succeed (its `retry-after`), in epoch ms. */
  private retryAt = 0;

  constructor(
    private readonly options: {
      /** Called after every successful (re)connect, once subscriptions are in place. */
      onConnected: () => void;
      /** Called whenever the socket closes, for example to check whether the session ended. */
      onClosed: () => void;
      createClient?: (config: StompConfig) => Client;
      /** Waits before a connect attempt; injectable for tests. */
      wait?: (ms: number) => Promise<void>;
    },
  ) {
    const create = options.createClient ?? ((config: StompConfig) => new Client(config));
    const wait =
      options.wait ?? ((ms: number) => new Promise<void>((done) => setTimeout(done, ms)));
    this.client = create({
      reconnectDelay: 1000,
      maxReconnectDelay: maxBackoffMs,
      reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
      heartbeatIncoming: 10_000,
      heartbeatOutgoing: 10_000,
      beforeConnect: async (client) => {
        const delay = Math.max(this.retryAt - Date.now(), quickDropBackoff(this.quickDrops));
        // The client skips the connect if it was stopped meanwhile.
        if (delay > 0) await wait(delay);
        // The CONNECT frame must carry the CSRF token matching the cookie sent with the handshake. Connects are rare
        // and a refused one would repeat, so each fetches a fresh token (which later writes then reuse).
        forgetCsrf();
        client.connectHeaders = { "X-CSRF-TOKEN": await csrf() };
      },
      onConnect: () => {
        this.connectedAt = Date.now();
        for (const [destination, feed] of this.feeds)
          feed.subscription = this.subscribe(destination);
        this.setStatus("live");
        this.options.onConnected();
      },
      onStompError: (frame) => {
        // A refusal under a limit says when to come back.
        const seconds = Number(frame.headers["retry-after"]);
        if (Number.isFinite(seconds) && seconds > 0)
          this.retryAt = Date.now() + Math.min(seconds, 300) * 1000;
      },
      onWebSocketClose: () => {
        if (this.connectedAt !== null) {
          this.quickDrops = Date.now() - this.connectedAt < stableAfterMs ? this.quickDrops + 1 : 0;
          this.connectedAt = null;
        }
        for (const feed of this.feeds.values()) feed.subscription = null;
        this.setStatus("connecting");
        this.options.onClosed();
      },
    });
  }

  get status() {
    return this.currentStatus;
  }

  start() {
    const scheme = window.location.protocol === "https:" ? "wss" : "ws";
    this.client.brokerURL = `${scheme}://${window.location.host}/api/ws`;
    this.client.activate();
  }

  stop() {
    void this.client.deactivate();
  }

  /** Listens to a destination until the returned function is called. */
  listen(destination: string, listener: Listener): () => void {
    let feed = this.feeds.get(destination);
    if (!feed) {
      feed = { listeners: new Set(), subscription: null };
      this.feeds.set(destination, feed);
      if (this.client.connected) feed.subscription = this.subscribe(destination);
    }
    feed.listeners.add(listener);
    return () => {
      const current = this.feeds.get(destination);
      if (!current) return;
      current.listeners.delete(listener);
      if (current.listeners.size > 0) return;
      this.feeds.delete(destination);
      if (this.client.connected) current.subscription?.unsubscribe();
    };
  }

  onStatus(listener: () => void): () => void {
    this.statusListeners.add(listener);
    return () => this.statusListeners.delete(listener);
  }

  private subscribe(destination: string): StompSubscription {
    return this.client.subscribe(destination, (message) => {
      let parsed: Invalidation;
      try {
        const result = invalidationSchema.safeParse(JSON.parse(message.body));
        if (!result.success) return;
        parsed = result.data;
      } catch {
        return;
      }
      // Invalidations may be redelivered; acting twice is harmless but wasteful. The same change can arrive on
      // two feeds (a table's own and the personal one), and each feed's listeners need it, so dedupe per feed.
      const seen = `${destination} ${parsed.eventId}`;
      if (this.recent.has(seen)) return;
      this.recent.add(seen);
      if (this.recent.size > recentLimit) this.recent.delete(this.recent.values().next().value!);
      for (const listener of this.feeds.get(destination)?.listeners ?? []) listener(parsed);
    });
  }

  private setStatus(status: RealtimeStatus) {
    if (status === this.currentStatus) return;
    this.currentStatus = status;
    for (const listener of this.statusListeners) listener();
  }
}

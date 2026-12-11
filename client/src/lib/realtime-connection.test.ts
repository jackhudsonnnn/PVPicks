import type { Client, IMessage, StompConfig } from "@stomp/stompjs";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { csrf } from "./api-client";
import {
  personalFeed,
  quickDropBackoff,
  RealtimeConnection,
  tableBetsFeed,
} from "./realtime-connection";

vi.mock("./api-client", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api-client")>()),
  csrf: vi.fn(),
  forgetCsrf: vi.fn(),
}));

const table = "123e4567-e89b-42d3-a456-426614174001";
const bet = "123e4567-e89b-42d3-a456-426614174002";

/** A controllable stand-in for the STOMP client. */
class FakeClient {
  connected = false;
  brokerURL = "";
  connectHeaders = {};
  subscriptions = new Map<string, (message: IMessage) => void>();
  unsubscribed: string[] = [];
  constructor(readonly config: StompConfig) {}
  activate() {}
  deactivate() {
    return Promise.resolve();
  }
  subscribe(destination: string, callback: (message: IMessage) => void) {
    this.subscriptions.set(destination, callback);
    return { id: destination, unsubscribe: () => this.unsubscribed.push(destination) };
  }
  async connect() {
    await this.config.beforeConnect?.(this as unknown as Client);
    this.connected = true;
    this.config.onConnect?.({} as never);
  }
  error(headers: Record<string, string>) {
    this.config.onStompError?.({ command: "ERROR", headers } as never);
  }
  close() {
    this.connected = false;
    this.subscriptions.clear();
    this.config.onWebSocketClose?.({} as never);
  }
  deliver(destination: string, body: object | string) {
    const message = { body: typeof body === "string" ? body : JSON.stringify(body) } as IMessage;
    this.subscriptions.get(destination)?.(message);
  }
}

function setup() {
  let client!: FakeClient;
  const onConnected = vi.fn();
  const onClosed = vi.fn();
  const wait = vi.fn((_ms: number) => Promise.resolve());
  const connection = new RealtimeConnection({
    onConnected,
    onClosed,
    createClient: (config) => {
      client = new FakeClient(config);
      return client as unknown as Client;
    },
    wait,
  });
  return { connection, client, onConnected, onClosed, wait };
}

const betChanged = {
  eventId: "123e4567-e89b-42d3-a456-426614174010",
  type: "bet.changed",
  schemaVersion: 1,
  occurredAt: "2026-11-13T12:00:00Z",
  tableId: table,
  resourceId: bet,
};

beforeEach(() => {
  vi.mocked(csrf).mockResolvedValue("csrf-token");
});

describe("RealtimeConnection", () => {
  it("sends the CSRF token on CONNECT and refetches after every (re)connect", async () => {
    const { client, onConnected, onClosed } = setup();
    await client.connect();
    expect(client.connectHeaders).toEqual({ "X-CSRF-TOKEN": "csrf-token" });
    expect(onConnected).toHaveBeenCalledOnce();
    client.close();
    expect(onClosed).toHaveBeenCalledOnce();
    await client.connect();
    expect(onConnected).toHaveBeenCalledTimes(2);
  });

  it("subscribes listened feeds on connect, resubscribes after reconnect, and unsubscribes", async () => {
    const { connection, client } = setup();
    const listener = vi.fn();
    const stop = connection.listen(tableBetsFeed(table), listener);
    await client.connect();
    client.deliver(tableBetsFeed(table), betChanged);
    expect(listener).toHaveBeenCalledWith(expect.objectContaining({ resourceId: bet }));
    client.close();
    await client.connect();
    client.deliver(tableBetsFeed(table), {
      ...betChanged,
      eventId: "123e4567-e89b-42d3-a456-426614174011",
    });
    expect(listener).toHaveBeenCalledTimes(2);
    stop();
    expect(client.unsubscribed).toEqual([tableBetsFeed(table)]);
  });

  it("ignores duplicates and messages that do not match the contract", async () => {
    const { connection, client } = setup();
    const listener = vi.fn();
    connection.listen(tableBetsFeed(table), listener);
    await client.connect();
    client.deliver(tableBetsFeed(table), betChanged);
    client.deliver(tableBetsFeed(table), betChanged);
    client.deliver(tableBetsFeed(table), { ...betChanged, eventId: "not-a-uuid" });
    client.deliver(tableBetsFeed(table), "not json");
    expect(listener).toHaveBeenCalledOnce();
  });

  it("delivers the same change once on each feed it arrives on", async () => {
    // The server sends a table's bet change on the table's feed and mirrors it on each member's personal feed.
    const { connection, client } = setup();
    const onTable = vi.fn();
    const onPersonal = vi.fn();
    connection.listen(tableBetsFeed(table), onTable);
    connection.listen(personalFeed, onPersonal);
    await client.connect();
    client.deliver(tableBetsFeed(table), betChanged);
    client.deliver(personalFeed, betChanged);
    client.deliver(personalFeed, betChanged);
    expect(onTable).toHaveBeenCalledOnce();
    expect(onPersonal).toHaveBeenCalledOnce();
  });

  it("backs off when connections keep dropping right after connecting", async () => {
    const { client, wait, onConnected } = setup();
    for (let i = 0; i < 6; i++) {
      await client.connect();
      client.close();
    }
    // One quick drop reconnects at once; later ones wait 2, 4, 8, 16 seconds.
    expect(wait.mock.calls.map(([ms]) => ms)).toEqual([2000, 4000, 8000, 16000]);
    expect(onConnected).toHaveBeenCalledTimes(6);
    expect(quickDropBackoff(20)).toBe(30_000);
  });

  it("starts over once a connection has stayed up", async () => {
    vi.useFakeTimers();
    try {
      const { client, wait } = setup();
      for (let i = 0; i < 3; i++) {
        await client.connect();
        client.close();
      }
      await client.connect();
      vi.advanceTimersByTime(60_000);
      client.close();
      wait.mockClear();
      await client.connect();
      expect(wait).not.toHaveBeenCalled();
    } finally {
      vi.useRealTimers();
    }
  });

  it("waits for the server's retry-after before reconnecting after a refusal", async () => {
    vi.useFakeTimers();
    try {
      const { client, wait } = setup();
      await client.connect();
      client.error({
        message: "Too many realtime subscriptions. Try again in 42 seconds.",
        "retry-after": "42",
      });
      client.close();
      await client.connect();
      expect(wait).toHaveBeenCalledWith(42_000);
      client.close();
      wait.mockClear();
      vi.advanceTimersByTime(42_000);
      await client.connect();
      // The 42 seconds are over; only the backoff for two quick drops in a row is left.
      expect(wait).toHaveBeenCalledExactlyOnceWith(2000);
    } finally {
      vi.useRealTimers();
    }
  });

  it("reports live and reconnecting status", async () => {
    const { connection, client } = setup();
    const changed = vi.fn();
    connection.onStatus(changed);
    expect(connection.status).toBe("connecting");
    await client.connect();
    expect(connection.status).toBe("live");
    client.close();
    expect(connection.status).toBe("connecting");
    expect(changed).toHaveBeenCalledTimes(2);
  });
});

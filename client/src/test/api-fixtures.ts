import type { Betting, Table } from "@/features/tables/api";
import type { ProposalOptions } from "@/features/bets/api";
/** Valid API payloads for client API tests: one player, their table and an active bet they picked. */

export const user = {
  id: "123e4567-e89b-42d3-a456-426614174000",
  username: "testuser",
  hue: 2,
  role: "PLAYER" as const,
};
const MODE_IDS = [
  "u2pick",
  "spreads",
  "totals",
  "player_props",
  "king_of_the_hill",
  "next_score",
  "predict_drive",
  "jackblack",
  "holdem",
];

/**
 * A table's `betting` as the server sends it: everything open, unless a test sets the server's reasons (`pick` turns
 * picking off; `propose` blocks every mode; `modes` / `leagues` block one each).
 */
export function betting({
  pick = null,
  propose = null,
  modes = {},
  leagues = {},
}: {
  pick?: string | null;
  propose?: string | null;
  modes?: Record<string, string>;
  leagues?: Record<string, string>;
} = {}): Betting {
  const proposeReason = pick ?? propose;
  return {
    pickReason: pick,
    proposeReason,
    modes: MODE_IDS.map((id) => {
      const reason = proposeReason ?? modes[id] ?? null;
      return { id, available: reason === null, reason };
    }),
    leagues: ["NBA", "NFL"].map((id) => {
      const reason = leagues[id] ?? null;
      return { id, available: reason === null, reason };
    }),
  };
}

export const table = {
  id: "123e4567-e89b-42d3-a456-426614174001",
  name: "Test table",
  emoji: "🏟️",
  memberIds: [user.id],
  hostId: user.id,
  hostsOnlyBets: false,
  u2pickEnabled: true,
  pollsEnabled: true,
  jackblackEnabled: true,
  holdemEnabled: true,
  sportsModesOff: [] as Table["sportsModesOff"],
  leaguesOff: [] as Table["leaguesOff"],
  disabledPermissions: {},
  startingPointsCents: 100000,
  betting: betting(),
};
export const bet = {
  id: "123e4567-e89b-42d3-a456-426614174002",
  tableId: table.id,
  proposerId: user.id,
  modeId: "u2pick",
  config: {},
  question: "Who wins?",
  choices: ["Yes", "No"],
  wagerCents: 100,
  forFun: false,
  status: "ACTIVE",
  locksAt: "2026-11-11T12:00:00+00:00",
  createdAt: "2026-11-11T11:58:00+00:00",
  resultFinal: false,
  pickCount: 1,
  myPick: "Yes",
  myParticipation: "picked",
  participantIds: [user.id],
  viewerCanCall: false,
  viewerCanOverride: false,
  viewerCanJoin: false,
  viewerCanRematch: false,
  viewerCanVote: false,
};
/** A 200 JSON response. */
export const json = (value: unknown) => new Response(JSON.stringify(value), { status: 200 });

/** A small GIF library like `GET /gifs` returns. */
export const gifCatalog = {
  categories: [
    { id: "hype", label: "Hype" },
    { id: "money", label: "Money" },
  ],
  gifs: [
    {
      id: "g1",
      url: "https://media.tenor.com/5lPd211l4iUAAAAM/cowboys-touchdown.gif",
      alt: "Touchdown celebration",
      category: "hype",
      tags: ["touchdown"],
    },
    {
      id: "g7",
      url: "https://media.tenor.com/example/money.gif",
      alt: "Making it rain",
      category: "money",
      tags: ["money"],
    },
  ],
};

/** What `GET /modes` returns today: the proposal limits, every mode available, and the card games' setups. */
export const proposalOptions: ProposalOptions = {
  wagerCents: { min: 10, max: 1000, start: 100 },
  pickWindowSec: { choices: [30, 60, 120, 300, 600], start: 60 },
  modes: [
    {
      id: "u2pick",
      level: "beginner" as const,
      available: true,
      leagues: ["NBA" as const, "NFL" as const, "CUSTOM" as const],
    },
    ...(["spreads", "totals", "player_props", "king_of_the_hill", "next_score"] as const).map(
      (id) => ({
        id,
        level: "medium" as const,
        available: true,
        leagues: ["NBA" as const, "NFL" as const],
      }),
    ),
    { id: "predict_drive", level: "medium" as const, available: true, leagues: ["NFL" as const] },
    {
      id: "jackblack",
      level: "medium" as const,
      available: true,
      leagues: ["CARD_GAMES" as const],
      settings: {
        decisionSec: { min: 10, max: 60 },
        players: { min: 2, max: 7 },
        defaults: {
          doubling: true,
          splitting: true,
          blackjackPays: "3:2",
          decisionSec: 30,
          minPlayers: 2,
          maxPlayers: 7,
        },
      },
    },
    {
      id: "holdem",
      level: "advanced" as const,
      available: true,
      leagues: ["CARD_GAMES" as const],
      settings: {
        decisionSec: { min: 10, max: 60 },
        players: { min: 2, max: 9 },
        stackBigBlinds: 10,
        defaults: { decisionSec: 30, minPlayers: 2, maxPlayers: 9 },
      },
    },
  ],
};

/** A whole table as `GET /tables` lists it for `viewerId`: a summary with a member preview, never every member. */
export function summaryOf(
  whole: {
    id: string;
    name: string;
    emoji: string;
    memberIds: string[];
    hostId: string;
    hostsOnlyBets?: boolean;
    sportsModesOff?: Table["sportsModesOff"];
    leaguesOff?: Table["leaguesOff"];
    disabledPermissions: Record<string, ("bets" | "text" | "react" | "gifs" | "polls")[]>;
    betting?: Betting;
  },
  viewerId: string,
  extra: { lastBetAt?: string; joinedAt?: string } = {},
) {
  return {
    id: whole.id,
    name: whole.name,
    emoji: whole.emoji,
    host: whole.hostId === viewerId,
    memberCount: whole.memberIds.length,
    memberPreview: whole.memberIds.slice(0, 4),
    joinedAt: extra.joinedAt ?? "2026-11-01T00:00:00Z",
    ...(extra.lastBetAt ? { lastBetAt: extra.lastBetAt } : {}),
    betting: whole.betting ?? betting(),
  };
}

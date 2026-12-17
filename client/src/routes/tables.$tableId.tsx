import { createFileRoute } from "@tanstack/react-router";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** A ticker game id ("NBA-401585123", "NBA-DEV-demo-nba1-4886"); the server checks it again on proposal. */
const GAME_ID = /^[\w.:-]{1,64}$/;

export const Route = createFileRoute("/tables/$tableId")({
  head: () => ({
    meta: [
      { title: "Table | P2Picks" },
      {
        name: "description",
        content: "Take a seat, chat with your tablemates and bet on live NFL and NBA games.",
      },
      { property: "og:title", content: "Table | P2Picks" },
      {
        property: "og:description",
        content: "Take a seat, chat with your tablemates and bet on live NFL and NBA games.",
      },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
    ],
  }),
  // ?tab=peers opens the Peers (members) tab, e.g. from a ticket's player avatars; ?profile=<user id> opens that
  // person's profile, e.g. from a ticket's proposer; ?resend=<bet id> opens the proposal sheet filled in with that
  // finished bet's terms; ?game=<game id> (from the game page) opens it with only the sports modes, on that game;
  // ?bet=<bet id> (a ticket's table name) brings that bet to the felt, if it's still there.
  validateSearch: (
    search: Record<string, unknown>,
  ): { tab?: "peers"; profile?: string; resend?: string; game?: string; bet?: string } => ({
    ...(search["tab"] === "peers" ? { tab: "peers" as const } : {}),
    ...(typeof search["profile"] === "string" && UUID.test(search["profile"])
      ? { profile: search["profile"] }
      : {}),
    ...(typeof search["resend"] === "string" && UUID.test(search["resend"])
      ? { resend: search["resend"] }
      : {}),
    ...(typeof search["game"] === "string" && GAME_ID.test(search["game"])
      ? { game: search["game"] }
      : {}),
    ...(typeof search["bet"] === "string" && UUID.test(search["bet"])
      ? { bet: search["bet"] }
      : {}),
  }),
  // The root renders App for every path; this route only provides the path and page metadata.
  component: () => null,
});

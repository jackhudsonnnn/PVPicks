import { createFileRoute } from "@tanstack/react-router";

const description = "Pick one of today's games, then a table, and propose a bet on it.";

export const Route = createFileRoute("/games")({
  head: () => ({
    meta: [
      { title: "Games | P2Picks" },
      { name: "description", content: description },
      { property: "og:title", content: "Games | P2Picks" },
      { property: "og:description", content: description },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
    ],
  }),
  // ?game=<game id> is the chosen game (a score strip item links here with it).
  validateSearch: (search: Record<string, unknown>): { game?: string } =>
    typeof search["game"] === "string" && /^[\w.:-]{1,64}$/.test(search["game"])
      ? { game: search["game"] }
      : {},
  // The root renders App for every path; this route only provides the path and page metadata.
  component: () => null,
});

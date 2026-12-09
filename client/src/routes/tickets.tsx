import { createFileRoute } from "@tanstack/react-router";

const STATUSES = ["ACTIVE", "PENDING", "SETTLED", "WASHED"] as const;
type TicketStatus = (typeof STATUSES)[number];

const description = "Every bet at your tables: open picks, locked pots, results and washes.";

export const Route = createFileRoute("/tickets")({
  head: () => ({
    meta: [
      { title: "Tickets | P2Picks" },
      { name: "description", content: description },
      { property: "og:title", content: "Tickets | P2Picks" },
      { property: "og:description", content: description },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary" },
    ],
  }),
  // ?table=<id> narrows the list to one table; ?status= opens that tab and ?bet=<id> scrolls to that ticket (a
  // ticket's table link on the table's own page).
  validateSearch: (
    search: Record<string, unknown>,
  ): { table?: string; bet?: string; status?: TicketStatus } => ({
    ...(typeof search["table"] === "string" ? { table: search["table"] } : {}),
    ...(typeof search["bet"] === "string" ? { bet: search["bet"] } : {}),
    ...(STATUSES.includes(search["status"] as TicketStatus)
      ? { status: search["status"] as TicketStatus }
      : {}),
  }),
  // The root renders App for every path; this route only provides the path and page metadata.
  component: () => null,
});

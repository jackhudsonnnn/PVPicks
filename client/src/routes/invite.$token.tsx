import { createFileRoute } from "@tanstack/react-router";

export const Route = createFileRoute("/invite/$token")({
  head: () => ({
    meta: [
      { title: "You're invited | P2Picks" },
      { name: "description", content: "A friend shared this link with you on P2Picks." },
      { property: "og:title", content: "You're invited | P2Picks" },
      { property: "og:description", content: "A friend shared this link with you on P2Picks." },
      { name: "twitter:card", content: "summary" },
      { name: "robots", content: "noindex" },
    ],
  }),
  // The root renders App for every path; this route only provides the path and page metadata.
  component: () => null,
});

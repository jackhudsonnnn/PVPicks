/** The Propose sheet's tabs, the ways to start a bet: the table's suggested bets, the bet box, or a mode to set up. */
export type ProposeStart = "for-you" | "type" | "all";

/** Each tab's name, in the order the tabs show. */
export const START_LABELS: Record<ProposeStart, string> = {
  "for-you": "For you",
  type: "Type a bet",
  all: "All modes",
};

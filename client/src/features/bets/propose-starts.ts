/**
 * The Propose sheet's tabs, the ways to start a bet: the table's suggested bets, the bet box, or U2Pick's setup (back
 * from it, every mode). Writing your own question comes last, so suggested and typed bets come first (owner, 2026-12-23).
 */
export type ProposeStart = "for-you" | "type" | "u2pick";

/** Each tab's name, in the order the tabs show. */
export const START_LABELS: Record<ProposeStart, string> = {
  "for-you": "For you",
  type: "Type a bet",
  u2pick: "U2Pick",
};

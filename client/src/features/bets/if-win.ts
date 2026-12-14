import { formatCents } from "@/lib/money";
import type { Bet } from "./api";

/**
 * What comes back if your pick wins: your points plus your share, both from the server (`viewerIfWin`), or that it
 * would wash. The felt's stake line and the ticket's footer show the same text.
 */
export function ifWinText(inCents: number, ifWin: NonNullable<Bet["viewerIfWin"]>) {
  return "washes" in ifWin ? "It washes" : `+${formatCents(inCents + ifWin.upCents)}`;
}

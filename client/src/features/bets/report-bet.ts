import { createContext, useContext } from "react";
import type { Bet } from "./api";

/**
 * Where a bet can be reported from: the page that owns the report dialog (the table page) provides it, and the bet's
 * Details then offers "Report this bet" on other people's bets. Bets don't depend on social, so the report dialog
 * stays there (block audit, 2026-12-22).
 */
export const ReportBetContext = createContext<((bet: Bet) => void) | null>(null);

export function useReportBet() {
  return useContext(ReportBetContext);
}

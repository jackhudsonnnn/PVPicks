import type { ComponentType } from "react";
import type { Bet } from "@/features/bets/api";
import type { ModeId } from "@/features/bets/types";
import type { Table, TableSummary } from "@/features/tables";
import type { User } from "@/features/people";
import type { BetActions } from "./bet-controls";
import type { TicketSuggest } from "./ticket-frame";
import { PickTicket } from "./pick/pick-ticket";
import { PickStage } from "./pick/pick-stage";
import { useSportsLiveLoading } from "./sports/sports-live";
import { useCardGameLoading } from "@/features/bets/use-card-game";
import { HoldemTicket } from "./holdem/holdem-ticket";
import { HoldemStage } from "./holdem/holdem-stage";
import { JackblackTicket } from "./jackblack/jackblack-ticket";
import { JackblackStage } from "./jackblack/jackblack-stage";

/**
 * Where each mode's own views are picked, the one place that switches on the mode to draw a bet: its ticket, and its
 * stage (what's live under the bet's hero in the middle of the table's felt). A mode's views live in its folder
 * (`holdem/`, `jackblack/`, `pick/` for U2Pick and the sports modes, `sports/` for what only sports bets show) and
 * draw with the shared `widgets/`, so the same widget can sit on a ticket and on the felt.
 */

export interface TicketProps {
  bet: Bet;
  /** The ticket's table: your summary of it (Home and Tickets), or the whole table (a suggested bet in Propose). */
  table: Table | TableSummary;
  className?: string | undefined;
  /** Without them the ticket renders as a preview. */
  actions?: BetActions | undefined;
  /** A suggested bet (a preview): its send arrow and editable numbers (`TicketSuggest`). */
  suggest?: TicketSuggest | undefined;
}

export interface StageProps {
  bet: Bet;
  /** A big phone's felt: draw a size up (`sm` screens already are). */
  roomy: boolean;
  /** While you can pick a side: tapping one asks to confirm it, right over the felt (pick bets). */
  onPick?: ((choice: string) => void) | undefined;
}

interface ModeView {
  Ticket: ComponentType<TicketProps>;
  Stage: ComponentType<StageProps>;
  /** Whether the data the stage draws is still on its first load: the felt holds its middle until it's in. */
  useStageLoading: (bet: Bet, user: User) => boolean;
}

const PICK: ModeView = {
  Ticket: PickTicket,
  Stage: PickStage,
  useStageLoading: useSportsLiveLoading,
};

export const MODE_VIEWS: Record<ModeId, ModeView> = {
  u2pick: PICK,
  spreads: PICK,
  totals: PICK,
  player_props: PICK,
  king_of_the_hill: PICK,
  next_score: PICK,
  predict_drive: PICK,
  jackblack: {
    Ticket: JackblackTicket,
    Stage: JackblackStage,
    useStageLoading: useCardGameLoading,
  },
  holdem: { Ticket: HoldemTicket, Stage: HoldemStage, useStageLoading: useCardGameLoading },
};

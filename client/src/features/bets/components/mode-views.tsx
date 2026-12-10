import type { ComponentType } from "react";
import type { Bet } from "@/features/bets/api";
import type { ModeId } from "@/features/bets/types";
import type { Table, TableSummary } from "@/features/tables";
import type { User } from "@/features/people";
import type { BetActions } from "./bet-controls";
import { PickTicket } from "./pick/pick-ticket";
import { PickStage } from "./pick/pick-stage";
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
  /** The whole table (on its page) or your summary of it (ticket lists): either has what a ticket needs. */
  table: Table | TableSummary;
  user: User;
  expire: () => void;
  /** Profile cache key shared by every name and avatar on the page. */
  peopleKey: readonly string[];
  className?: string | undefined;
  /** Without them the ticket renders as a preview. */
  actions?: BetActions | undefined;
  /** A side tapped on the felt: the ticket opens with its confirmation open (pick bets). */
  initialPick?: string | undefined;
}

export interface StageProps {
  bet: Bet;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
  /** A big phone's felt: draw a size up (`sm` screens already are). */
  roomy: boolean;
  /** While you can pick a side: tapping one opens the ticket with its confirmation (pick bets). */
  onPick?: ((choice: string) => void) | undefined;
}

interface ModeView {
  Ticket: ComponentType<TicketProps>;
  Stage: ComponentType<StageProps>;
}

const PICK: ModeView = { Ticket: PickTicket, Stage: PickStage };

export const MODE_VIEWS: Record<ModeId, ModeView> = {
  u2pick: PICK,
  spreads: PICK,
  totals: PICK,
  player_props: PICK,
  king_of_the_hill: PICK,
  predict_drive: PICK,
  next_score: PICK,
  jackblack: { Ticket: JackblackTicket, Stage: JackblackStage },
  holdem: { Ticket: HoldemTicket, Stage: HoldemStage },
};

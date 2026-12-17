import { MODE_VIEWS, type TicketProps } from "./mode-views";

/** A bet as a ticket, drawn by its mode (`MODE_VIEWS`): picked (U2Pick, sports) or played (card games). */
export function BetTicket(props: TicketProps) {
  const { Ticket } = MODE_VIEWS[props.bet.modeId];
  return <Ticket {...props} />;
}

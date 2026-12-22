import { useState } from "react";
import type { ProposalOptions, SuggestedBet } from "@/features/bets/api";
import { previewBetFrom } from "@/features/bets/preview-bet";
import type { Table } from "@/features/tables";
import { useUser } from "@/features/people";
import type { BetIntent } from "@/features/bets/actions";
import { BetTicket } from "@/features/bets/components/ticket";
import { SendArrow } from "./send-arrow";
import { WagerChip, WindowChip } from "./ticket-chip";
import { suggestionIntent } from "./suggestion-intent";

/**
 * One of the table's suggested bets as the ticket it'll be once sent (a preview), with its send arrow where the status
 * sits and its wager and window as chips in the footer: they start at the table's usual ones and can be changed before
 * sending.
 */
export function SuggestedTicket({
  item,
  table,
  offer,
  canSend,
  onSend,
}: {
  item: SuggestedBet;
  table: Table;
  /** The wager limit and window choices (`GET /modes`). */
  offer: ProposalOptions | undefined;
  canSend: boolean;
  onSend: (intent: BetIntent) => void;
}) {
  const user = useUser();
  const [wagerCents, setWager] = useState(item.wagerCents);
  const [windowSec, setWindow] = useState(item.windowSec);
  // Its clock isn't shown (the send arrow is), so when it starts doesn't matter: fixed so the ticket doesn't redraw.
  const [at] = useState(() => Date.now());
  const card = item.modeId === "jackblack" || item.modeId === "holdem";
  const bet = previewBetFrom({
    id: item.suggestionId,
    terms: {
      modeId: item.modeId,
      config: item.config,
      question: item.question,
      choices: item.choices,
      ...(item.gameId === null ? {} : { gameId: item.gameId }),
      ...(item.includesOvertime === null ? {} : { includesOvertime: item.includesOvertime }),
    },
    tableId: table.id,
    proposerId: user.id,
    wagerCents,
    windowSec,
    at,
  });
  const intent = suggestionIntent(item, table.id, wagerCents, windowSec);
  const windows = offer?.pickWindowSec.choices ?? [item.windowSec];
  return (
    <BetTicket
      bet={bet}
      table={table}
      suggest={{
        action: (
          <SendArrow
            label={`Send to ${table.name}`}
            disabled={!canSend || intent === null}
            onSend={() => intent && onSend(intent)}
          />
        ),
        stats: [
          {
            label:
              item.modeId === "jackblack"
                ? "Ante"
                : item.modeId === "holdem"
                  ? "Big blind"
                  : "Wager",
            value: (
              <WagerChip
                cents={wagerCents}
                max={offer?.wagerCents.max ?? item.wagerCents}
                name={
                  item.modeId === "jackblack"
                    ? "Ante"
                    : item.modeId === "holdem"
                      ? "Big blind"
                      : "Wager"
                }
                onChange={setWager}
              />
            ),
          },
          {
            label: card ? "Join window" : "Pick window",
            value: (
              <WindowChip
                sec={windowSec}
                choices={
                  windows.includes(windowSec)
                    ? windows
                    : [...windows, windowSec].sort((a, b) => a - b)
                }
                name={card ? "Join window" : "Pick window"}
                onChange={setWindow}
              />
            ),
          },
        ],
      }}
    />
  );
}

import { useState } from "react";
import type { ProposalOptions, SuggestedBet } from "@/features/bets/api";
import { previewBetFrom } from "@/features/bets/preview-bet";
import type { Table } from "@/features/tables";
import { useUser } from "@/features/people";
import { BetTicket } from "@/features/bets/components/ticket";
import { PreviewArrow } from "./preview-arrow";
import { EditButton } from "./edit-button";
import { WagerChip, WindowChip } from "./ticket-chip";

/**
 * One of the table's suggested bets as the ticket it'll be once sent (a preview), with its arrow where the status
 * sits and its wager and window as chips in the footer: they start at the table's usual ones and can be changed before
 * sending. The arrow opens it on Preview, to look over and send there; the Edit button beside it opens the bet's setup.
 * Both take what the ticket shows (`onOpen`).
 */
export function SuggestedTicket({
  item,
  table,
  offer,
  canSend,
  onOpen,
}: {
  item: SuggestedBet;
  table: Table;
  /** The wager limit and window choices (`GET /modes`). */
  offer: ProposalOptions | undefined;
  canSend: boolean;
  /** Opens the bet on Preview (the arrow) or its setup (Edit), with the wager and window on the chips. */
  onOpen: (wagerCents: number, windowSec: number, land: "preview" | "setup") => void;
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
  const windows = offer?.pickWindowSec.choices ?? [item.windowSec];
  return (
    <BetTicket
      bet={bet}
      table={table}
      suggest={{
        action: (
          <div className="flex shrink-0 items-center gap-1.5">
            <EditButton disabled={!canSend} onEdit={() => onOpen(wagerCents, windowSec, "setup")} />
            <PreviewArrow
              disabled={!canSend}
              onPreview={() => onOpen(wagerCents, windowSec, "preview")}
            />
          </div>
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

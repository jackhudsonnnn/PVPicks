import { useState } from "react";
import { X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import type { GameAction, GameMove } from "@/features/bets/card-moves";
import { ValueSlider } from "@/features/bets/components/form-parts";
import { GAME_OUTLINE } from "@/features/bets/components/card-game/play-area";

/** A button's words: its move, read the way the server says (`as`), with what a call costs. */
function label(move: GameMove) {
  switch (move.action) {
    case "deal":
      return move.as === "hit" ? "Hit" : move.as === "stand" ? "Stand" : "Flip";
    case "call":
      return `Call ${formatCents(move.amount ?? 0)}`;
    case "raise":
      return move.as === "bet" ? "Bet…" : "Raise…";
    case "all_in":
      return "All in";
    case "check_fold":
      return "Check/Fold";
    case "call_any":
      return "Call any";
    default:
      return move.action.charAt(0).toUpperCase() + move.action.slice(1);
  }
}

/** The filled button in a row: the move that goes on (hit, the dealer's button, a raise), or a pre-move that's set. */
const PRIMARY = new Set<GameMove["action"]>(["hit", "deal", "raise", "all_in"]);

/**
 * Your buttons in a card game, in one row, exactly as the server sent them (`moves`): each sends its move, a raise
 * opens its amount (`onRaise`), and a pre-move that's set clears when tapped again. A button the server marks not
 * allowed stays in place, greyed, so the ticket never changes shape.
 */
export function GameMoves({
  moves,
  disabled,
  onMove,
  onRaise,
}: {
  moves: GameMove[];
  disabled: boolean;
  onMove: (action: GameAction) => void;
  onRaise: () => void;
}) {
  return (
    <div
      className="grid h-9 gap-2"
      style={{ gridTemplateColumns: `repeat(${moves.length}, minmax(0, 1fr))` }}
    >
      {moves.map((move) => {
        const filled = move.armed ?? PRIMARY.has(move.action);
        return (
          <Button
            key={move.action}
            size="sm"
            variant={filled ? "default" : "outline"}
            aria-pressed={move.armed}
            className={cn("h-9", !filled && GAME_OUTLINE)}
            disabled={disabled || !move.enabled}
            onClick={() =>
              move.action === "raise" ? onRaise() : onMove(move.armed ? "no_pre_move" : move.action)
            }
          >
            {label(move)}
          </Button>
        );
      })}
    </div>
  );
}

/**
 * A raise's amount: takes over the felt below the board (seats, status and moves) at their exact height, so the card
 * doesn't change size. Quick amounts, a slider between the server's bounds, and the raise (all in at the top). The X
 * goes back to your moves.
 */
export function RaisePanel({
  raise,
  toCall,
  pot,
  currentBet,
  step,
  disabled,
  onMove,
  onClose,
}: {
  raise: GameMove;
  /** What a call costs now; 0 to check. */
  toCall: number;
  pot: number;
  currentBet: number;
  step: number;
  disabled: boolean;
  onMove: (action: GameAction, amount?: number) => void;
  onClose: () => void;
}) {
  const min = raise.min ?? 0;
  const max = raise.max ?? 0;
  const [to, setTo] = useState(min);
  const raiseTo = Math.min(Math.max(to, min), max);
  const bet = raise.as === "bet";
  // A pot-sized raise: call, then raise by everything in the pot after the call.
  const potAfterCall = pot + toCall;
  const clamp = (v: number) => Math.min(Math.max(Math.round(v), min), max);
  const quick = [
    { label: "Min", to: min },
    { label: "½ Pot", to: clamp(currentBet + potAfterCall / 2) },
    { label: "Pot", to: clamp(currentBet + potAfterCall) },
    { label: "All in", to: max },
  ];
  return (
    <div className="flex h-full flex-col gap-1.5">
      <div className="flex shrink-0 gap-1.5">
        {quick.map((q) => (
          <Button
            key={q.label}
            size="sm"
            variant="outline"
            className={cn(
              "h-8 min-w-0 flex-1 px-1 text-xs",
              GAME_OUTLINE,
              raiseTo === q.to && "border-primary",
            )}
            onClick={() => setTo(q.to)}
          >
            {q.label}
          </Button>
        ))}
        <Button
          size="icon"
          variant="outline"
          className={cn("size-8 shrink-0", GAME_OUTLINE)}
          onClick={onClose}
          aria-label="Cancel raise"
        >
          <X />
        </Button>
      </div>
      <div className="min-h-0 flex-1">
        <ValueSlider
          value={raiseTo}
          min={min}
          max={max}
          step={Math.max(1, step)}
          format={(v) => formatCents(v)}
          label={bet ? "Bet" : "Raise to"}
          onChange={setTo}
        />
      </div>
      <Button
        size="sm"
        className="h-9 w-full shrink-0"
        disabled={disabled}
        onClick={() => {
          if (raiseTo >= max) onMove("all_in");
          else onMove("raise", raiseTo);
          onClose();
        }}
      >
        {raiseTo >= max ? "All in" : `${bet ? "Bet" : "Raise"} ${formatCents(raiseTo)}`}
      </Button>
    </div>
  );
}

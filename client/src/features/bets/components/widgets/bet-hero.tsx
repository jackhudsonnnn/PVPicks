import { Info, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";

/**
 * The top of a bet in the middle of the felt: the mode and the wager on their own lines (white, then green) with the
 * mode's icon as tall as both, then the question. `large` draws it a size up (a big phone; `sm` screens already are).
 * With `onDetails`, a circled i right after the last word opens the bet's details, as on a ticket.
 */
export function BetHero({
  icon: Icon,
  mode,
  wager,
  question,
  large = false,
  onDetails,
}: {
  icon: LucideIcon;
  mode: string;
  wager: string;
  question?: string | undefined;
  large?: boolean;
  onDetails?: (() => void) | undefined;
}) {
  const info = onDetails && (
    <button
      type="button"
      onClick={onDetails}
      aria-label="Details"
      className="ml-1 inline-flex size-6 items-center tracking-normal justify-center rounded-full align-middle text-muted-foreground transition-colors hover:text-foreground"
    >
      <Info className="size-4" />
    </button>
  );
  return (
    <div className="flex flex-col items-center gap-2 text-center sm:gap-3">
      <div
        className={cn(
          "flex items-center gap-2 font-mono font-bold uppercase leading-tight tracking-[0.2em]",
          large ? "text-xs" : "text-[10px] sm:text-xs",
        )}
      >
        <Icon
          className={cn("shrink-0 text-foreground", large ? "size-8" : "size-6 sm:size-8")}
          aria-hidden
        />
        <div className="text-left">
          <p className="text-foreground">
            {mode}
            {/* No question (Hold'em): after the mode's name, since the wager line can wrap. */}
            {!question && info}
          </p>
          <p className="text-primary">{wager}</p>
        </div>
      </div>
      {question && (
        <h2 className="line-clamp-4 break-words font-display text-lg font-bold leading-tight sm:text-2xl">
          {question}
          {info}
        </h2>
      )}
    </div>
  );
}

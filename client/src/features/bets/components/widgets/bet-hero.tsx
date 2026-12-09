import type { LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";

/**
 * The top of a bet in the middle of the felt: the mode and the wager on their own lines (white, then green) with the
 * mode's icon as tall as both, then the question and a quiet line under it (a game's score). `large` draws it a size
 * up (a big phone; `sm` screens already are).
 */
export function BetHero({
  icon: Icon,
  mode,
  wager,
  question,
  subtitle,
  large = false,
}: {
  icon: LucideIcon;
  mode: string;
  wager: string;
  question?: string | undefined;
  subtitle?: string | undefined;
  large?: boolean;
}) {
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
          <p className="text-foreground">{mode}</p>
          <p className="text-primary">{wager}</p>
        </div>
      </div>
      {question && (
        <h2 className="line-clamp-4 break-words font-display text-lg font-bold leading-tight sm:text-2xl">
          {question}
        </h2>
      )}
      {subtitle && (
        <p className="font-mono text-[10px] text-muted-foreground sm:text-xs">{subtitle}</p>
      )}
    </div>
  );
}

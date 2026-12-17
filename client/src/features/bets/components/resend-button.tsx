import { Link } from "@tanstack/react-router";
import { RotateCcw } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { Bet } from "@/features/bets/api";

/**
 * "Resend" on a finished (resolved or washed) ticket: opens its table's proposal sheet on the preview of the same terms
 * (owner decisions, 2026-11-24 and 2026-12-10), or the mode's setup started over when they no longer work
 * (`ProposeBetSheet`). Anyone who may propose there can; it's checked like any new bet, so a line already passed is
 * refused with the reason.
 */
export function ResendButton({ bet, tableId }: { bet: Bet; tableId: string }) {
  if (bet.status !== "SETTLED" && bet.status !== "WASHED") return null;
  return (
    <Button
      asChild
      variant="ghost"
      size="sm"
      className="h-7 gap-1 px-2 text-xs text-ticket-muted hover:bg-ticket-foreground/10 hover:text-ticket-foreground"
    >
      <Link to="/tables/$tableId" params={{ tableId }} search={{ resend: bet.id }}>
        <RotateCcw className="size-3.5" /> Resend
      </Link>
    </Button>
  );
}

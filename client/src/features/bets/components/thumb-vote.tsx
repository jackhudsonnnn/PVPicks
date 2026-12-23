import { useEffect, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { ThumbsDown, ThumbsUp } from "lucide-react";
import { toast } from "sonner";
import { backendErrorMessage } from "@/lib/api-client";
import { keys } from "@/lib/query-keys";
import { cn } from "@/lib/utils";
import { useUser } from "@/features/people";
import { setBetVote, type Bet } from "@/features/bets/api";

type Vote = "up" | "down";

/**
 * Your thumb on a bet, in its ticket footer (owner, 2026-12-22: not on the felt): small and subdued, shown while the
 * server says you can vote (`viewerCanVote`). Tapping a thumb sets it; tapping it again clears it. Only you see it.
 */
export function ThumbVote({
  bet,
}: {
  bet: Pick<Bet, "id" | "tableId" | "viewerCanVote" | "myVote">;
}) {
  const user = useUser();
  const queryClient = useQueryClient();
  const [mine, setMine] = useState<Vote | null>(bet.myVote ?? null);
  const [sending, setSending] = useState(false);
  useEffect(() => setMine(bet.myVote ?? null), [bet.myVote]);
  if (!bet.viewerCanVote) return null;

  const tap = (vote: Vote) => {
    if (sending) return;
    const before = mine;
    const next = mine === vote ? null : vote;
    setMine(next);
    setSending(true);
    setBetVote(bet.id, next)
      .then(() =>
        Promise.all([
          queryClient.invalidateQueries({ queryKey: keys.myBets(user.id) }),
          queryClient.invalidateQueries({ queryKey: keys.tableBets(user.id, bet.tableId) }),
        ]),
      )
      .catch((error: unknown) => {
        setMine(before);
        toast.error(backendErrorMessage(error));
      })
      .finally(() => setSending(false));
  };

  return (
    <div className="flex items-center gap-0.5" role="group" aria-label="Your vote on this bet">
      {(["up", "down"] as const).map((vote) => {
        const Icon = vote === "up" ? ThumbsUp : ThumbsDown;
        const on = mine === vote;
        return (
          <button
            key={vote}
            type="button"
            aria-label={vote === "up" ? "Thumbs up" : "Thumbs down"}
            aria-pressed={on}
            disabled={sending}
            onClick={() => tap(vote)}
            className={cn(
              "flex size-7 items-center justify-center rounded-full transition-colors",
              on ? "text-ticket-foreground" : "text-ticket-muted opacity-60 hover:opacity-100",
            )}
          >
            <Icon className={cn("size-4", on && "fill-current")} />
          </button>
        );
      })}
    </div>
  );
}

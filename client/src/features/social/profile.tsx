import { useState } from "react";
import { Ban, Flag, UserPlus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { ConfirmAction } from "@/components/confirm-action";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { EmptyState } from "@/components/empty-state";
import { ScrollContainer } from "@/components/scroll-container";
import { MODES, StatusBadge, ticketStatus, useMemberBets, useMemberRecord } from "@/features/bets";
import { LoadMore } from "@/components/load-more";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { backendErrorMessage } from "@/lib/api-client";
import { type Table } from "@/features/tables";
import { PersonAvatar, usePerson, useUser } from "@/features/people";
import { BlockDialog, ReportDialog, type SocialActions } from "./safety";
import { useRelationships } from "./queries";
import { withSentRelationships } from "./rules";
import { LoadingList } from "@/components/loading";

/**
 * Someone at this table: their record and bets here, and Follow, Report or Block. Bets you can't see yet (their Active
 * picks) never show.
 */
export function ProfileDialog({
  userId,
  table,
  social,
  onOpenBet,
  onOpenChange,
}: {
  userId: string | null;
  table: Table;
  social: SocialActions;
  onOpenBet: (betId: string) => void;
  onOpenChange: (open: boolean) => void;
}) {
  const user = useUser();
  const id = userId ?? user.id;
  const self = id === user.id;
  const person = usePerson(id);
  const name = person?.name ?? "…";
  const record = useMemberRecord(user.id, table.id, id);
  const history = useMemberBets(user.id, table.id, id);
  const theirs = history.data?.pages.flatMap((page) => page.items) ?? [];
  const stats = record.data ?? { played: 0, won: 0, lost: 0, netCents: 0 };

  return (
    <Dialog open={!!userId} onOpenChange={onOpenChange}>
      <DialogContent className="flex max-h-[85dvh] flex-col gap-4">
        <DialogHeader className="flex-row items-center gap-4 space-y-0 text-left">
          <PersonAvatar id={id} size="lg" className="ring-0" />
          <div className="min-w-0">
            <DialogTitle className="break-words font-display text-3xl font-black uppercase leading-none">
              {name}
            </DialogTitle>
            <DialogDescription className="mt-1 flex flex-wrap gap-x-3 font-mono text-xs">
              <span className="text-muted-foreground">{stats.played} played</span>
              <span className="text-muted-foreground">
                {stats.won}W {stats.lost}L
              </span>
              <span className="text-muted-foreground">
                <span
                  className={
                    stats.netCents > 0 ? "text-win" : stats.netCents < 0 ? "text-loss" : ""
                  }
                >
                  {formatCents(stats.netCents, true)}
                </span>{" "}
                here
              </span>
            </DialogDescription>
          </div>
        </DialogHeader>

        {!self && userId && <SafetyButtons userId={id} name={name} table={table} social={social} />}

        <ScrollContainer isVisible={false} className="-mx-1 min-h-0 flex-1 px-1">
          {history.isPending ? (
            <LoadingList label="Loading bets" rows={3} rowClassName="h-20" className="py-4" />
          ) : history.isError ? (
            <p role="alert">{backendErrorMessage(history.error)}</p>
          ) : theirs.length === 0 ? (
            <EmptyState className="py-8">No bets here yet.</EmptyState>
          ) : (
            <ul className="space-y-2">
              {theirs.map((bet) => {
                const mode = MODES.find((m) => m.id === bet.modeId)!;
                const pick = bet.picks?.find((p) => p.userId === id)?.choice;
                const delta = bet.deltasCents?.[id];
                return (
                  <li key={bet.id}>
                    <button
                      type="button"
                      onClick={() => {
                        onOpenChange(false);
                        onOpenBet(bet.id);
                      }}
                      className="flex w-full items-center gap-3 rounded-xl border bg-surface p-3 text-left transition-colors hover:border-primary/60"
                    >
                      <span className="min-w-0 flex-1">
                        <span className="block font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
                          {[
                            mode.name,
                            bet.proposerId === id && "Proposed",
                            pick && `Picked ${pick}`,
                          ]
                            .filter(Boolean)
                            .join(", ")}
                        </span>
                        <span className="line-clamp-2 break-words text-sm font-semibold">
                          {bet.question}
                        </span>
                      </span>
                      <span className="flex shrink-0 flex-col items-end gap-1">
                        <StatusBadge
                          status={ticketStatus(bet)}
                          className="px-1.5 py-0.5 text-[10px]"
                        />
                        {delta !== undefined && (
                          <span
                            className={cn(
                              "font-mono text-xs font-bold",
                              delta > 0 ? "text-win" : "text-loss",
                            )}
                          >
                            {formatCents(delta, true)}
                          </span>
                        )}
                      </span>
                    </button>
                  </li>
                );
              })}
              {history.hasNextPage && (
                <li>
                  <LoadMore
                    loading={history.isFetchingNextPage}
                    onLoad={() => void history.fetchNextPage()}
                  />
                </li>
              )}
            </ul>
          )}
        </ScrollContainer>
      </DialogContent>
    </Dialog>
  );
}

function SafetyButtons({
  userId,
  name,
  table,
  social,
}: {
  userId: string;
  name: string;
  table: Table;
  social: SocialActions;
}) {
  const user = useUser();
  const [report, setReport] = useState(false);
  const [block, setBlock] = useState(false);
  const relationships = useRelationships(user.id);
  const people = relationships.data && withSentRelationships(relationships.data, social.sending);
  const blocked = people?.blockedIds.includes(userId) ?? false;
  const following = people?.followingIds.includes(userId) ?? false;
  const followsYou = people?.followerIds.includes(userId) ?? false;
  const disabled = !people || social.blocked;

  return (
    <div className="flex flex-wrap gap-2">
      {!blocked &&
        (following ? (
          <ConfirmAction
            label="Unfollow"
            title={`Unfollow ${name}?`}
            description={
              followsYou
                ? "You'll no longer be friends. They keep following you, and you can follow them again later."
                : "You can follow them again later."
            }
            disabled={disabled}
            onConfirm={() => social.start({ kind: "follow", userId, follow: false })}
          />
        ) : (
          <Button
            size="sm"
            disabled={disabled}
            onClick={() => social.start({ kind: "follow", userId, follow: true })}
          >
            <UserPlus /> {followsYou ? "Follow back" : "Follow"}
          </Button>
        ))}
      <Button size="sm" variant="outline" onClick={() => setReport(true)}>
        <Flag /> Report
      </Button>
      <Button size="sm" variant="outline" onClick={() => setBlock(true)}>
        <Ban /> {blocked ? "Unblock" : "Block"}
      </Button>
      <ReportDialog
        userId={userId}
        name={name}
        viewerId={user.id}
        actions={social}
        context={{ tableId: table.id }}
        open={report}
        onOpenChange={setReport}
      />
      <BlockDialog
        userId={userId}
        name={name}
        viewerId={user.id}
        actions={social}
        open={block}
        onOpenChange={setBlock}
      />
    </div>
  );
}

import { plural } from "@/lib/plural";
import { useState } from "react";
import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { PageEdge } from "@/components/client-pages";
import { ScrollContainer } from "@/components/scroll-container";
import { LogIn, Search } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { LoadingList } from "@/components/loading";
import { ConfirmAction } from "@/components/confirm-action";
import { backendErrorMessage } from "@/lib/api-client";
import { useUser } from "@/features/people";
import { userKey } from "@/lib/query-keys";
import { cn } from "@/lib/utils";
import { deletePlayer, listPlayers, type AdminPlayer } from "./api";
import { ago } from "./format";
import { NameAvatar } from "./avatar";
import { useDebounced } from "@/lib/use-debounced";
import { signInAs } from "@/features/auth";
import { useDemo } from "@/features/devdata";

/**
 * Player accounts: search by username, open one's audit (which shows their email), delete one. Players create their own
 * accounts with Google sign-in. In dev with the demo on, each card also has Sign in as.
 */
export function PlayerList({
  selected,
  onOpen,
  onClose,
}: {
  /** The selected player: their card is highlighted and their audit open. */
  selected: string | null;
  onOpen: (playerId: string) => void;
  /** Deselects: closes the audit. */
  onClose: () => void;
}) {
  const user = useUser();
  const queryClient = useQueryClient();
  const [search, setSearch] = useState("");
  const term = useDebounced(search.trim().toLowerCase());
  const key = userKey(user.id, "admin-players");
  const players = useInfiniteQuery({
    queryKey: [...key, term],
    queryFn: ({ pageParam, signal }) => listPlayers(pageParam, signal, term),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
  const playerList = players.data?.pages.flatMap((page) => page.items) ?? [];
  // Dev with the demo on: any player is one tap away, the stand-in for the demo's old account picker.
  const demo = useDemo(user.id).data;
  const signInAsPlayer = useMutation({
    mutationFn: (player: AdminPlayer) => signInAs(player.id),
    // A full load starts the player's session clean, as a fresh sign-in would.
    onSuccess: () => window.location.assign("/"),
    onError: (failure) => toast.error(backendErrorMessage(failure)),
  });
  const remove = useMutation({
    mutationFn: (player: AdminPlayer) => deletePlayer(player.id),
    onSuccess: (washed, player) => {
      if (selected === player.id) onClose();
      toast.success(
        `Deleted ${player.username}.${washed ? ` ${plural(washed, "open bet")} washed.` : ""}`,
      );
      void queryClient.invalidateQueries({ queryKey: key });
    },
    onError: (failure) => toast.error(backendErrorMessage(failure)),
  });
  return (
    <section className="space-y-3" aria-labelledby="players-heading">
      <div className="flex flex-wrap items-center gap-2">
        <h2 id="players-heading" className={SECTION_HEADING}>
          Players
        </h2>
        <div className="relative ml-auto w-full sm:w-64">
          <Search className="pointer-events-none absolute left-2.5 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
          <Input
            aria-label="Search players"
            placeholder="Search usernames"
            className="h-9 pl-8"
            value={search}
            maxLength={15}
            onChange={(event) => setSearch(event.target.value)}
          />
        </div>
      </div>
      {players.isPending ? (
        <LoadingList label="Loading players" rows={1} rowClassName="h-32" />
      ) : players.isError ? (
        <p role="alert">{backendErrorMessage(players.error)}</p>
      ) : playerList.length === 0 ? (
        <p className="rounded-lg border bg-surface p-4 text-sm text-muted-foreground">
          {term ? "No usernames start with that." : "No players yet."}
        </p>
      ) : (
        <ScrollContainer
          isHorizontal
          isVisible={false}
          aria-label="Players"
          className="snap-x gap-3 pb-2 md:scrollbar-thin"
        >
          {playerList.map((player) => (
            <div
              key={player.id}
              className={cn(
                "relative flex w-60 shrink-0 snap-start flex-col gap-2 rounded-xl border bg-surface p-3",
                selected === player.id && "border-primary bg-primary/10",
              )}
            >
              <button
                type="button"
                className="flex min-w-0 items-center gap-2.5 text-left"
                aria-current={selected === player.id ? "true" : undefined}
                onClick={() => (selected === player.id ? onClose() : onOpen(player.id))}
              >
                <NameAvatar name={player.username} hue={player.hue} size="md" />
                <span className="min-w-0">
                  <span className="block truncate font-semibold">{player.username}</span>
                  <span className="block truncate text-xs text-muted-foreground">
                    {describe(player)}
                  </span>
                </span>
              </button>
              <div className="flex min-h-6 flex-wrap items-center gap-1.5">
                {player.status === "FROZEN" && <Chip tone="bad">Frozen</Chip>}
                {player.strikes > 0 && <Chip tone="warn">{player.strikes}/3</Chip>}
                {player.openReports > 0 && (
                  <Chip tone="warn">{plural(player.openReports, "report")}</Chip>
                )}
              </div>
              {demo && (
                <Button
                  size="sm"
                  variant="outline"
                  disabled={signInAsPlayer.isPending}
                  aria-label={`Sign in as ${player.username}`}
                  onClick={() => signInAsPlayer.mutate(player)}
                >
                  <LogIn /> Sign in as
                </Button>
              )}
              <ConfirmAction
                label="Delete account"
                variant="ghost"
                className="w-full text-loss hover:text-loss"
                title={`Delete ${player.username}?`}
                description="This can't be undone, and it can disrupt their tables: every open bet they're in washes for everyone, they leave every table (if they're a table's only host, its earliest member takes over). Points already won or lost and their standings stay, as Deleted user. Their username becomes free, and they can sign up again with Google."
                disabled={remove.isPending}
                onConfirm={() => remove.mutate(player)}
              />
            </div>
          ))}
          {players.hasNextPage && !players.isFetchingNextPage && (
            <PageEdge
              onMore={() => void players.fetchNextPage()}
              label="Load more"
              className="w-24 shrink-0 self-stretch"
            />
          )}
        </ScrollContainer>
      )}
    </section>
  );
}

/** The small uppercase section heading used across the admin pages. */
export const SECTION_HEADING =
  "font-mono text-xs font-bold uppercase tracking-[0.2em] text-muted-foreground";

export function Chip({
  tone = "muted",
  children,
}: {
  tone?: "muted" | "warn" | "bad" | "good";
  children: React.ReactNode;
}) {
  return (
    <span
      className={cn(
        "inline-flex shrink-0 items-center rounded px-1.5 py-0.5 font-mono text-[10px] font-bold uppercase",
        tone === "muted" && "bg-muted text-muted-foreground",
        tone === "warn" && "bg-[var(--viz-warning)]/15 text-[var(--viz-warning)]",
        tone === "bad" && "bg-loss/15 text-loss",
        tone === "good" && "bg-win/15 text-win",
      )}
    >
      {children}
    </span>
  );
}

function describe(player: AdminPlayer) {
  return player.lastSignInAt ? `Signed in ${ago(player.lastSignInAt)}` : "Never signed in";
}

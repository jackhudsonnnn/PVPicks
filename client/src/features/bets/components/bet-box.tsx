import { useLayoutEffect, useRef, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { ArrowUp, LoaderCircle } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectLabel,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { backendErrorMessage } from "@/lib/api-client";
import { cn } from "@/lib/utils";
import { useUser } from "@/features/people";
import { tickerStatus, useTicker } from "@/features/sports";
import { modeReason, type Table } from "@/features/tables";
import { useBetBoxInfo } from "@/features/bets/use-bet-box-info";
import type { ProposeFilterState } from "@/features/bets/use-propose-filters";
import {
  readBetBox,
  type BetBoxHints,
  type BetBoxReading,
  type ProposalOptions,
} from "@/features/bets/api";
import { MODES } from "@/features/bets/modes";
import { isSportsMode, proposableGames } from "@/features/bets/sports-model";
import {
  BET_LEAGUES,
  LEAGUE_LABELS,
  isSportsLeague,
  type BetLeague,
} from "@/features/bets/leagues";

const ANY = "any";

/**
 * The bet box, the Propose sheet's Type a bet tab: the player types a bet ("Curry over 4.5 threes, 2 pts") and the server
 * reads it into the form's terms (never a bet). Three dropdowns steer it, each "any" by default: the league (only the
 * modes in it, as `GET /modes` says: NBA, NFL, Custom or Card games), the game (today's games that can take bets, in
 * the sports leagues listed; it sets its league, and is off for Custom, Card games or a mode that isn't a sports one)
 * and the mode (wins over the reading). They list only what the table offers. A refusal or error shows under the box; a reading goes to `onReading`. Hidden when the
 * server doesn't offer typing.
 */
export function BetBox({
  table,
  offer,
  filters,
  onReading,
}: {
  table: Table;
  /** `GET /modes`: which modes can be proposed and each mode's leagues. */
  offer: ProposalOptions | undefined;
  /** League, Game and Mode, shared with For you. */
  filters: ProposeFilterState;
  onReading: (reading: BetBoxReading) => void;
}) {
  const user = useUser();
  const info = useBetBoxInfo();
  const ticker = useTicker(user.id);
  const [text, setText] = useState("");
  const input = useRef<HTMLTextAreaElement>(null);
  // One line that grows with the message, up to its max height (then it scrolls).
  useLayoutEffect(() => {
    const el = input.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${el.scrollHeight + el.offsetHeight - el.clientHeight}px`;
  }, [text, info?.available]);
  const league = filters.filters.league?.id ?? ANY;
  const mode = filters.filters.mode?.id ?? ANY;
  const gameId = filters.filters.game?.id ?? ANY;
  const [problem, setProblem] = useState<string | null>(null);
  const read = useMutation({
    mutationFn: ({ message, hints }: { message: string; hints: BetBoxHints }) =>
      readBetBox(table.id, message, hints),
    onSuccess: (reading) => {
      if (reading.landing === "refused") {
        setProblem(reading.message);
        return;
      }
      setProblem(null);
      onReading(reading);
    },
    onError: (error) => setProblem(backendErrorMessage(error)),
  });

  // Until the server says whether typing is offered, hold the box's place so the modes below don't jump.
  if (info === undefined) return <BetBoxSkeleton />;
  if (!info.available) return null;

  const leaguesOf = (id: string): readonly BetLeague[] =>
    offer?.modes.find((m) => m.id === id)?.leagues ?? [];
  // The modes the table offers, then the leagues they're in (a sports league only while the table has it on).
  const offered = MODES.filter(
    (m) =>
      offer?.modes.find((o) => o.id === m.id)?.available === true &&
      modeReason(table, m.id) === null,
  );
  const sportsOn = (l: BetLeague) => table.betting.leagues.some((t) => t.id === l && t.available);
  const leagues = BET_LEAGUES.filter(
    (l) => (!isSportsLeague(l) || sportsOn(l)) && offered.some((m) => leaguesOf(m.id).includes(l)),
  );
  const modes = offered.filter(
    (m) => league === ANY || leaguesOf(m.id).includes(league as BetLeague),
  );
  // Today's games that can take bets, in the sports leagues listed above (and the chosen one).
  const games = proposableGames(ticker.data).filter(
    (g) => leagues.includes(g.league) && (league === ANY || g.league === league),
  );
  const game = games.find((g) => g.id === gameId);
  // A game steers sports bets only: off for Custom, Card games, or a mode that isn't a sports one.
  const gameOff =
    (league !== ANY && !isSportsLeague(league as BetLeague)) ||
    (mode !== ANY && !isSportsMode(mode)) ||
    games.length === 0;
  const busy = read.isPending;

  // The shared choices keep each other consistent (`useProposeFilters`); a chosen one this box doesn't list (set in
  // For you) stays listed by name.
  const chosenLeague = filters.filters.league;
  const otherLeague = chosenLeague && !leagues.includes(chosenLeague.id as BetLeague);
  const chosenMode = filters.filters.mode;
  const otherMode = chosenMode && !modes.some((m) => m.id === chosenMode.id);
  const chooseLeague = (next: string) =>
    filters.choose(
      "league",
      next === ANY
        ? null
        : { id: next, label: LEAGUE_LABELS[next as BetLeague] ?? chosenLeague?.label ?? next },
    );
  const chooseGame = (next: string) => {
    const picked = games.find((g) => g.id === next);
    filters.choose(
      "game",
      picked
        ? { id: picked.id, label: `${picked.away.abbreviation} @ ${picked.home.abbreviation}` }
        : null,
    );
  };
  const chooseMode = (next: string) =>
    filters.choose(
      "mode",
      next === ANY
        ? null
        : { id: next, label: MODES.find((m) => m.id === next)?.name ?? chosenMode?.label ?? next },
    );

  function send() {
    const message = text.trim();
    if (!message || busy) return;
    setProblem(null);
    read.mutate({
      message,
      hints: {
        ...(league === ANY ? {} : { league }),
        ...(mode === ANY ? {} : { mode }),
        ...(game && !gameOff ? { gameId: game.id } : {}),
      },
    });
  }

  // Closed on "any", each dropdown shows just its name ("Window"); "Any window" didn't fit a 375 px phone.
  const steer = "h-8 min-w-0 gap-1 bg-background px-2 text-xs [&>svg]:size-3.5";
  // Out of a card, so the dropdowns sit where For you's do and stay put when the tabs switch.
  return (
    <div className="space-y-3">
      <div className="grid grid-cols-3 gap-1.5">
        <Select value={league} onValueChange={chooseLeague} disabled={busy}>
          <SelectTrigger className={steer} aria-label="League">
            <SelectValue>{league === ANY ? "League" : undefined}</SelectValue>
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ANY}>Any league</SelectItem>
            {leagues.map((l) => (
              <SelectItem key={l} value={l}>
                {LEAGUE_LABELS[l]}
              </SelectItem>
            ))}
            {otherLeague && <SelectItem value={chosenLeague.id}>{chosenLeague.label}</SelectItem>}
          </SelectContent>
        </Select>
        <Select
          value={game && !gameOff ? game.id : ANY}
          onValueChange={chooseGame}
          disabled={busy || gameOff}
        >
          <SelectTrigger className={steer} aria-label="Game">
            <SelectValue>
              {game && !gameOff ? `${game.away.abbreviation} @ ${game.home.abbreviation}` : "Game"}
            </SelectValue>
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ANY}>Any game</SelectItem>
            {/* By league, so the codes the two share (HOU, JAX) can't be mixed up. */}
            {leagues.filter(isSportsLeague).map((l) => {
              const inLeague = games.filter((g) => g.league === l);
              return inLeague.length === 0 ? null : (
                <SelectGroup key={l}>
                  <SelectLabel>{LEAGUE_LABELS[l]}</SelectLabel>
                  {inLeague.map((g) => (
                    <SelectItem key={g.id} value={g.id}>
                      {g.away.abbreviation} @ {g.home.abbreviation}
                      <span className="text-muted-foreground"> · {tickerStatus(g)}</span>
                    </SelectItem>
                  ))}
                </SelectGroup>
              );
            })}
          </SelectContent>
        </Select>
        <Select value={mode} onValueChange={chooseMode} disabled={busy}>
          <SelectTrigger className={steer} aria-label="Mode">
            <SelectValue>{mode === ANY ? "Mode" : undefined}</SelectValue>
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ANY}>Any mode</SelectItem>
            {modes.map((m) => (
              <SelectItem key={m.id} value={m.id}>
                {m.name}
              </SelectItem>
            ))}
            {otherMode && <SelectItem value={chosenMode.id}>{chosenMode.label}</SelectItem>}
          </SelectContent>
        </Select>
      </div>

      <div>
        <div className="flex items-end gap-1.5">
          <Textarea
            ref={input}
            value={text}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => {
              // Enter sends; Shift+Enter starts a new line.
              if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault();
                send();
              }
            }}
            readOnly={busy}
            rows={1}
            enterKeyHint="send"
            placeholder="Describe your bet"
            aria-label="Type a bet"
            className="max-h-32 min-h-9 flex-1 resize-none bg-background py-[5px] text-base leading-6 sm:text-sm sm:leading-6"
          />
          <Button
            size="icon"
            className="size-9 shrink-0"
            onClick={send}
            disabled={busy || !text.trim()}
            aria-label={busy ? "Reading your bet" : "Set it up"}
          >
            {busy ? <LoaderCircle className="animate-spin" /> : <ArrowUp />}
          </Button>
        </div>

        {/* No margin of its own, so an empty status line takes no room. */}
        <div aria-live="polite">
          {busy && <p className="mt-2 text-xs text-muted-foreground">Reading your bet…</p>}
          {problem && !busy && (
            <p role="alert" className="mt-2 text-xs text-destructive">
              {problem}
            </p>
          )}
        </div>
      </div>
    </div>
  );
}

/** The bet box's outline while `GET /bet-box` loads: the dropdown row and the one-line box, at their real sizes. */
function BetBoxSkeleton() {
  const block = "animate-pulse rounded-md border bg-background";
  return (
    <div className="space-y-3" aria-busy>
      <div className="grid grid-cols-3 gap-1.5" aria-hidden>
        <div className={cn(block, "h-8")} />
        <div className={cn(block, "h-8")} />
        <div className={cn(block, "h-8")} />
      </div>
      <div className="flex items-end gap-1.5" aria-hidden>
        <div className={cn(block, "h-9 flex-1")} />
        <div className={cn(block, "size-9 shrink-0")} />
      </div>
    </div>
  );
}

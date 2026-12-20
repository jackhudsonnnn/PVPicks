import { useLayoutEffect, useRef, useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { ArrowUp, Info, Keyboard, LoaderCircle } from "lucide-react";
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
import { userKey } from "@/lib/query-keys";
import { cn } from "@/lib/utils";
import { useUser } from "@/features/people";
import { tickerStatus, useTicker } from "@/features/sports";
import { modeReason, type Table } from "@/features/tables";
import {
  getBetBox,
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

/** Whether typing a bet is offered here: the server has the models' key. */
function useBetBoxInfo() {
  const user = useUser();
  return useQuery({
    queryKey: userKey(user.id, "bet-box"),
    queryFn: ({ signal }) => getBetBox(signal),
    staleTime: 5 * 60_000,
  }).data;
}

/**
 * The bet box at the top of the Propose sheet: the player types a bet ("Curry over 4.5 threes, 2 pts") and the server
 * reads it into the form's terms (never a bet). Three dropdowns steer it, each "any" by default: the league (only the
 * modes in it, as `GET /modes` says: NBA, NFL, Custom or Card games), the game (today's games that can take bets, in
 * the sports leagues listed; it sets its league, and is off for Custom, Card games or a mode that isn't a sports one)
 * and the mode (wins over the reading). They list only what the table offers. A refusal or error shows under the box; a reading goes to `onReading`. Hidden when the
 * server doesn't offer typing.
 */
export function BetBox({
  table,
  offer,
  onReading,
}: {
  table: Table;
  /** `GET /modes`: which modes can be proposed and each mode's leagues. */
  offer: ProposalOptions | undefined;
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
  const [league, setLeague] = useState(ANY);
  const [mode, setMode] = useState(ANY);
  const [gameId, setGameId] = useState(ANY);
  const [tips, setTips] = useState(false);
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

  function chooseLeague(next: string) {
    setLeague(next);
    // A league leaves only its modes and games: one outside it goes back to "any".
    if (next !== ANY && mode !== ANY && !leaguesOf(mode).includes(next as BetLeague)) setMode(ANY);
    if (next !== ANY && game && game.league !== next) setGameId(ANY);
  }

  function chooseGame(next: string) {
    setGameId(next);
    const picked = games.find((g) => g.id === next);
    if (!picked) return;
    // A game sets its league; a mode outside it goes back to "any".
    setLeague(picked.league);
    if (mode !== ANY && !leaguesOf(mode).includes(picked.league)) setMode(ANY);
  }

  function chooseMode(next: string) {
    setMode(next);
    // A mode outside the chosen league sets the league back to "any"; one that isn't a sports mode drops the game.
    if (next !== ANY && league !== ANY && !leaguesOf(next).includes(league as BetLeague))
      setLeague(ANY);
    if (next !== ANY && game && (!isSportsMode(next) || !leaguesOf(next).includes(game.league)))
      setGameId(ANY);
  }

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
  return (
    <BetBoxCard
      action={
        <Button
          variant="ghost"
          size="icon"
          className={cn(
            "ml-auto size-8 hover:bg-transparent",
            tips ? "text-primary" : "text-muted-foreground",
          )}
          onClick={() => setTips((open) => !open)}
          aria-label="Tips for typing a bet"
          aria-expanded={tips}
          aria-controls="bet-box-tips"
        >
          <Info />
        </Button>
      }
    >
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
      {tips && (
        <ul
          id="bet-box-tips"
          className="list-disc space-y-1.5 rounded-lg border bg-background py-2.5 pl-7 pr-3 text-xs text-muted-foreground"
        >
          {info.tips.map((tip) => (
            <li key={tip}>{tip}</li>
          ))}
        </ul>
      )}
    </BetBoxCard>
  );
}

/** The box's card, styled like a mode card in the list below it: the icon and name on top, then the controls. */
function BetBoxCard({
  children,
  action,
  loading = false,
}: {
  children: React.ReactNode;
  /** The tips (i), in the top-right corner. */
  action?: React.ReactNode;
  loading?: boolean;
}) {
  return (
    <section
      aria-busy={loading || undefined}
      className="space-y-3 rounded-xl border bg-surface p-4"
    >
      <div className="flex items-center gap-2.5">
        <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-primary/15 text-primary">
          <Keyboard className="size-5" />
        </span>
        <h3 className="font-display text-2xl font-bold uppercase leading-8">Type a bet</h3>
        {action}
      </div>
      {children}
    </section>
  );
}

/** The bet box's outline while `GET /bet-box` loads: the dropdown row and the one-line box, at their real sizes. */
function BetBoxSkeleton() {
  const block = "animate-pulse rounded-md border bg-background";
  return (
    <BetBoxCard loading>
      <div className="grid grid-cols-3 gap-1.5" aria-hidden>
        <div className={cn(block, "h-8")} />
        <div className={cn(block, "h-8")} />
        <div className={cn(block, "h-8")} />
      </div>
      <div className="flex items-end gap-1.5" aria-hidden>
        <div className={cn(block, "h-9 flex-1")} />
        <div className={cn(block, "size-9 shrink-0")} />
      </div>
    </BetBoxCard>
  );
}

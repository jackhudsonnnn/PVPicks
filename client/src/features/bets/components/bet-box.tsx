import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { ArrowUp, Info, LoaderCircle } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { backendErrorMessage } from "@/lib/api-client";
import { userKey } from "@/lib/query-keys";
import { cn } from "@/lib/utils";
import { useUser } from "@/features/people";
import { modeReason, type Table } from "@/features/tables";
import {
  getBetBox,
  readBetBox,
  type BetBoxHints,
  type BetBoxReading,
  type ProposalOptions,
} from "@/features/bets/api";
import { MODES } from "@/features/bets/modes";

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
 * reads it into the form's terms (never a bet). Three dropdowns steer it, each "any" by default: the league (its
 * games only, no card games), the mode (wins over the reading) and the pick window (wins over the message). They list
 * only what the table offers. A refusal or error shows under the box; a reading goes to `onReading`. Hidden when the
 * server doesn't offer typing.
 */
export function BetBox({
  table,
  offer,
  windowLabel,
  onReading,
}: {
  table: Table;
  /** `GET /modes`: which modes can be proposed, each sports mode's leagues, and the pick windows. */
  offer: ProposalOptions | undefined;
  windowLabel: (sec: number) => string;
  onReading: (reading: BetBoxReading) => void;
}) {
  const info = useBetBoxInfo();
  const [text, setText] = useState("");
  const [league, setLeague] = useState(ANY);
  const [mode, setMode] = useState(ANY);
  const [windowSec, setWindowSec] = useState(ANY);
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

  if (!info?.available) return null;

  const leagues = table.betting.leagues.filter((l) => l.available).map((l) => l.id);
  const leaguesOf = (id: string) => offer?.modes.find((m) => m.id === id)?.leagues;
  const modes = MODES.filter(
    (m) =>
      offer?.modes.find((o) => o.id === m.id)?.available === true &&
      modeReason(table, m.id) === null &&
      (league === ANY ||
        m.custom ||
        (!m.cardGame && (leaguesOf(m.id) ?? []).includes(league as "NBA" | "NFL"))),
  );
  const windows = offer?.pickWindowSec.choices ?? [];
  const busy = read.isPending;

  function chooseLeague(next: string) {
    setLeague(next);
    // A league leaves only its games' modes: a card game or a mode it doesn't offer goes back to "any".
    const def = MODES.find((m) => m.id === mode);
    if (
      next !== ANY &&
      def &&
      (def.cardGame || (!def.custom && !(leaguesOf(def.id) ?? []).includes(next as "NBA" | "NFL")))
    )
      setMode(ANY);
  }

  function chooseMode(next: string) {
    setMode(next);
    // A card game has no league.
    if (MODES.find((m) => m.id === next)?.cardGame) setLeague(ANY);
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
        ...(windowSec === ANY ? {} : { windowSec: Number(windowSec) }),
      },
    });
  }

  const steer = "h-8 min-w-0 bg-surface px-2.5 text-xs";
  return (
    <div className="space-y-2">
      <div className="grid grid-cols-3 gap-1.5">
        <Select value={league} onValueChange={chooseLeague} disabled={busy}>
          <SelectTrigger className={steer} aria-label="League">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ANY}>Any league</SelectItem>
            {leagues.map((l) => (
              <SelectItem key={l} value={l}>
                {l}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
        <Select value={mode} onValueChange={chooseMode} disabled={busy}>
          <SelectTrigger className={steer} aria-label="Mode">
            <SelectValue />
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
        <Select value={windowSec} onValueChange={setWindowSec} disabled={busy}>
          <SelectTrigger className={steer} aria-label="Pick window">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ANY}>Any window</SelectItem>
            {windows.map((sec) => (
              <SelectItem key={sec} value={String(sec)}>
                {windowLabel(sec)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>

      <div className="relative">
        <Textarea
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
          rows={2}
          enterKeyHint="send"
          placeholder="Type a bet, like “Celtics -4.5, 2 points”"
          aria-label="Type a bet"
          className="min-h-16 resize-none bg-surface pr-20 text-base sm:text-sm"
        />
        <div className="absolute bottom-1.5 right-1.5 flex items-center gap-1">
          <Button
            variant="ghost"
            size="icon"
            className={cn("size-8", tips ? "text-primary" : "text-muted-foreground")}
            onClick={() => setTips((open) => !open)}
            aria-label="Tips for typing a bet"
            aria-expanded={tips}
            aria-controls="bet-box-tips"
          >
            <Info />
          </Button>
          <Button
            size="icon"
            className="size-8"
            onClick={send}
            disabled={busy || !text.trim()}
            aria-label={busy ? "Reading your bet" : "Set it up"}
          >
            {busy ? <LoaderCircle className="animate-spin" /> : <ArrowUp />}
          </Button>
        </div>
      </div>

      <div aria-live="polite" className="space-y-2">
        {busy && <p className="text-xs text-muted-foreground">Reading your bet…</p>}
        {problem && !busy && (
          <p role="alert" className="text-xs text-destructive">
            {problem}
          </p>
        )}
      </div>
      {tips && (
        <ul
          id="bet-box-tips"
          className="list-disc space-y-1.5 rounded-lg border bg-surface py-2.5 pl-7 pr-3 text-xs text-muted-foreground"
        >
          {info.tips.map((tip) => (
            <li key={tip}>{tip}</li>
          ))}
        </ul>
      )}
    </div>
  );
}

import { useLatest } from "@/lib/use-latest";
import {
  useEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type SyntheticEvent,
} from "react";
import { ArrowLeft, Eye, Info, Send } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from "@/components/ui/sheet";
import { ScrollContainer } from "@/components/scroll-container";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { Section, ValueSlider } from "./form-parts";
import { windowLabel } from "@/lib/time";
import { NeedsContext } from "@/features/bets/setup-needs";
import { BetBox } from "./bet-box";
import { useBetBoxInfo } from "@/features/bets/use-bet-box-info";
import { useProposeFilters } from "@/features/bets/use-propose-filters";
import { START_LABELS, type ProposeStart } from "@/features/bets/propose-starts";
import { StartInfo } from "./start-info";
import { U2PickEditor } from "@/features/bets/components/pick/u2pick-editor";
import {
  JackblackSetup,
  JackblackWorstCase,
} from "@/features/bets/components/jackblack/jackblack-setup";
import { HoldemSetup, HoldemWorstCase } from "@/features/bets/components/holdem/holdem-setup";
import { holdemRulesSchema, type HoldemRules } from "@/features/bets/holdem";
import { jackblackRulesSchema, type JackblackRules } from "@/features/bets/jackblack";
import {
  seedFromBet,
  seedFromFill,
  seedFromSuggestion,
  type ProposalSeed,
} from "@/features/bets/proposal-seed";
import { previewBetFrom } from "@/features/bets/preview-bet";
import {
  MODES,
  type ModeDef,
  availabilityOf,
  cardSettingsOf,
  useCardGameQuote,
  useProposalOptions,
} from "@/features/bets/modes";
import { isSportsLeague } from "@/features/bets/leagues";
import { ModeGrid } from "./mode-grid";
import { ModeInfo } from "./mode-info";
import { SportsSetup } from "@/features/bets/components/sports/sports-setup";
import { useSportsDraft } from "@/features/bets/use-sports-draft";
import type { SettlerRule } from "@/features/bets/types";
import { useFormRules } from "@/lib/app-mode";
import { filledOptions, optionsProblem, textProblem } from "@/lib/form-rules";
import { formatCents } from "@/lib/money";
import { backendErrorMessage } from "@/lib/api-client";
import { cn } from "@/lib/utils";
import {
  reportBetBoxStep,
  type Bet,
  type BetBoxFill,
  type BetBoxReading,
  type SuggestedBet,
} from "@/features/bets/api";
import { modeReason, type Table } from "@/features/tables";
import { useUser } from "@/features/people";
import { BetDetailsBody } from "./bet-details";
import type { BetActions } from "./bet-controls";
import { useSuggestedFeed } from "@/features/bets/use-suggested-feed";
import { SuggestedFeed } from "./suggestions/suggested-feed";

type Start = ProposeStart;

/**
 * Propose a bet, from one of three tabs: send one of the table's suggested bets (For you, `SuggestedFeed`, with the
 * card games pinned on top), type it (Type a bet, `BetBox`), or write your own (U2Pick: its setup opens, and back from
 * it every mode, `ModeGrid`), set it up, preview its Details, send. With U2Pick off at the table, the U2Pick tab is
 * the mode list. The server
 * says which modes can be proposed; the rest show "Coming soon". The sheet opens on the first tab it offers, in that
 * order: For you isn't offered on a resend, for a game, or where the player can't propose, and moves on to the next
 * tab when the table has no suggestions; Type a bet isn't offered for a game or when the server doesn't offer typing.
 * Opened for a game (`forGame`, from the game page), it offers only the modes in that game's league (its sports modes
 * and U2Pick) and starts a sports mode on that game; the game can still be changed in the setup.
 *
 * A resent bet (`from`), a typed one and a suggested one (its Edit button) fill the form from a `ProposalSeed`. A
 * suggested bet opens on its setup, and sent in its own mode it stays linked to its suggestion (the server marks it
 * edited when its terms changed); back from the setup, the feed is at that ticket. A resent bet opens on its preview
 * (owner decision, 2026-12-10); a card game, which has no preview, on its filled-in setup. Resent terms that no longer
 * work (its game stopped taking bets, a player left the roster) say so in a toast and start the mode's setup over. A
 * typed bet lands where the server says: the preview, or the setup with the fields to look at marked and its notes as
 * toasts; when two modes were close, a switch row on the setup flips between both readings. What the player then does
 * with it (sent as is, edited then sent, backed out) goes back for the bet entry log.
 */
export function ProposeBetSheet({
  open,
  onOpenChange,
  table,
  actions,
  from,
  forGame,
}: {
  /** Resend: a finished bet whose terms fill the form (the proposer can change them before sending). */
  from?: Bet | undefined;
  /** A game id from the game page: only the modes in its league, a sports mode starting on this game. */
  forGame?: string | null | undefined;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  table: Table;
  actions: BetActions;
}) {
  const user = useUser();
  const [mode, setMode] = useState<ModeDef | null>(null);
  const [question, setQuestion] = useState("");
  const forms = useFormRules();
  const [options, setOptions] = useState(["Yes", "No"]);
  const [settledBy, setSettledBy] = useState<SettlerRule>("hosts");
  // The limits, starting values and card game setups are the server's (`GET /modes`); until the proposer
  // changes them (or a resend fills them), these stay null and the server's starting values show.
  const offer = useProposalOptions();
  const [wagerChoice, setWager] = useState<number | null>(null);
  const wager = wagerChoice ?? offer?.wagerCents.start ?? 0;
  // The slider's 0 is a 4fun bet: no points at stake and nothing tracked.
  const forFun = wager === 0;
  const [timerChoice, setTimer] = useState<number | null>(null);
  const windows = offer?.pickWindowSec.choices ?? [];
  // The offered window nearest the one chosen (a resend's may not be on offer).
  const timer = windows.reduce(
    (best, w) => {
      const want = timerChoice ?? offer?.pickWindowSec.start ?? w;
      return best === null || Math.abs(w - want) < Math.abs(best - want) ? w : best;
    },
    null as number | null,
  );
  const [previewing, setPreviewing] = useState(false);
  // The mode's info (the (i) beside its name), shown in place of the setup.
  const [about, setAbout] = useState(false);
  const leaguesByMode = useMemo(
    () => new Map((offer?.modes ?? []).map((m) => [m.id, m.leagues] as const)),
    [offer],
  );
  const levelsByMode = useMemo(
    () => new Map((offer?.modes ?? []).map((m) => [m.id, m.level] as const)),
    [offer],
  );
  const jackblackSettings = cardSettingsOf(offer, "jackblack");
  const holdemSettings = cardSettingsOf(offer, "holdem");
  const [rulesChoice, setRules] = useState<JackblackRules | null>(null);
  const rules = rulesChoice ?? jackblackRulesSchema.safeParse(jackblackSettings?.defaults).data;
  const [holdemChoice, setHoldemRules] = useState<HoldemRules | null>(null);
  const holdemRules = holdemChoice ?? holdemRulesSchema.safeParse(holdemSettings?.defaults).data;
  const cardMode = mode?.cardGame;
  const cardRules = cardMode === "holdem" ? holdemRules : rules;
  const quote = useCardGameQuote(
    cardMode ?? "jackblack",
    { wagerCents: wager, ...cardRules },
    !!cardMode && !!cardRules,
  );
  // Leagues closed at the table, and those whose data plan doesn't offer the mode (`GET /modes`).
  function closedLeaguesFor(modeId: string | undefined) {
    const modeLeagues = offer?.modes.find((m) => m.id === modeId)?.leagues;
    return table.betting.leagues
      .filter(
        (league) =>
          !league.available ||
          (modeLeagues !== undefined && !modeLeagues.some((l) => l === league.id)),
      )
      .map((league) => league.id);
  }
  // The terms filling the form: a typed bet's (the bet box) or a suggested bet's (its Edit button), else a resent bet's.
  const [given, setGiven] = useState<ProposalSeed | null>(null);
  const resent = useMemo(() => (from ? seedFromBet(from) : undefined), [from]);
  const seed = given ?? resent;
  // Each Edit tap is a new handover, so the same ticket edited twice fills the form twice.
  const handovers = useRef(0);
  // The suggested ticket last opened for editing: back from its setup, the feed comes back at it.
  const [returnTo, setReturnTo] = useState<string | null>(null);
  // The typed bet being set up, for the bet entry log: its readings (two when the modes were close) and whether the
  // player has touched the setup since it landed. Reported once, when it's sent or left.
  const typedEntry = useRef<{ id: string; edited: boolean } | null>(null);
  // The typed bet's notes on screen: a newer reading, or the bet sent or left, clears them.
  const noteToasts = useRef<(string | number)[]>([]);
  const [readings, setReadings] = useState<BetBoxFill[]>([]);
  const sports = useSportsDraft(mode, open, seed, closedLeaguesFor(mode?.id));
  // The seed whose filled-in terms still need checking before the preview opens.
  const [checking, setChecking] = useState<string | null>(null);
  // The suggested bets: a new feed each time the sheet opens (not for a resend or a game, which start elsewhere).
  const feedOffered = !forGame && !from;
  // League, Game and Mode: one choice for For you and Type a bet.
  const filters = useProposeFilters(open, offer);
  const feed = useSuggestedFeed({
    tableId: table.id,
    active: open && feedOffered,
    filters: filters.ids,
  });
  const showFeed = feedOffered && feed.canSend;
  // Typing isn't offered for a game (the sheet only sets up bets on it) or without the server's models.
  const typing = useBetBoxInfo();
  const canType = !forGame && typing?.available !== false;
  const starts = useMemo(
    () =>
      (["for-you", "type", "u2pick"] as const)
        .filter((id) => (id === "for-you" ? showFeed : id === "type" ? canType : true))
        .map((id) => ({ id, label: START_LABELS[id] })),
    [showFeed, canType],
  );
  const [chosenStart, setStart] = useState<Start>("for-you");
  // The chosen tab, or the first one offered when it isn't (yet).
  const start = starts.some((s) => s.id === chosenStart)
    ? chosenStart
    : (starts[0]?.id ?? "u2pick");
  // The U2Pick tab opens U2Pick's setup; back from it (or with U2Pick off, or for a game) the tab is every mode.
  const u2pickMode = MODES.find((m) => m.id === "u2pick");
  const u2pickOpen =
    !forGame &&
    u2pickMode !== undefined &&
    (availabilityOf(offer)?.get("u2pick") ?? false) &&
    !modeReason(table, "u2pick");
  const [listModes, setListModes] = useState(false);
  // Once the player picks a tab, it stays; until then, an empty first page moves on to the next tab.
  const startChosen = useRef(false);
  useEffect(() => {
    if (!open) return;
    startChosen.current = false;
    setStart("for-you");
    setListModes(false);
  }, [open]);
  const emptyFeed = feed.loaded && feed.items.length === 0 && Object.keys(filters.ids).length === 0;
  useEffect(() => {
    if (emptyFeed && !startChosen.current) setStart(canType ? "type" : "u2pick");
  }, [emptyFeed, canType]);
  const onFeed = start === "for-you";
  // The sheet's scrolling box: the feed reads what's on screen against it.
  const [scrollRoot, setScrollRoot] = useState<HTMLDivElement | null>(null);

  // Fill the form from a seed once the sheet opens with it (only when new terms are handed over, not as they change).
  // A card game's settings fill in over its starting rules.
  const handed = useLatest({
    seed,
    jackblack: jackblackSettings?.defaults,
    holdem: holdemSettings?.defaults,
  });
  const seedKey = seed?.key;
  useEffect(() => {
    const { seed, jackblack, holdem } = handed.current;
    if (!open || !seedKey || !seed) return;
    const def = MODES.find((m) => m.id === seed.modeId);
    if (!def) return;
    setMode(def);
    setAbout(false);
    setPreviewing(false);
    setWager(seed.wagerCents);
    setTimer(seed.durationSec);
    setQuestion(seed.question ?? "");
    setOptions(seed.choices ?? ["Yes", "No"]);
    setSettledBy(seed.settledBy ?? "hosts");
    setRules(
      def.cardGame === "jackblack" && seed.rules
        ? (jackblackRulesSchema.safeParse({ ...jackblack, ...seed.rules }).data ?? null)
        : null,
    );
    setHoldemRules(
      def.cardGame === "holdem" && seed.rules
        ? (holdemRulesSchema.safeParse({ ...holdem, ...seed.rules }).data ?? null)
        : null,
    );
    setChecking(seed.land === "preview" ? seed.key : null);
  }, [open, seedKey, handed]);
  // The fields a typed bet left to look at, marked on its mode's setup.
  const needs = useMemo(
    () =>
      new Set(
        seed?.source === "typed" && seed.modeId === mode?.id ? seed.needs : [],
      ) as ReadonlySet<string>,
    [seed, mode],
  );
  // The server's reason this mode (or, before one is chosen, any bet) can't be proposed here.
  const block = mode ? modeReason(table, mode.id) : table.betting.proposeReason;
  const askedGame = forGame ? sports.ticker.data?.find((g) => g.id === forGame) : undefined;
  // Opened for a game, only the modes in its league (the sports modes and U2Pick); until the game and the modes
  // load, every mode in a sports league.
  const gameModes = MODES.filter((m) =>
    offer
      ? (leaguesByMode.get(m.id) ?? []).some((l) =>
          askedGame ? l === askedGame.league : isSportsLeague(l),
        )
      : !m.cardGame,
  );
  const availability = availabilityOf(offer);
  const busy = actions.busy || !!actions.pending || !!actions.storageError;
  // The server's word on a card game's settings: its refusal of the quote says what's wrong.
  const quoteProblem = quote.error ? backendErrorMessage(quote.error) : null;
  const customProblem =
    textProblem(forms?.u2pickQuestion, question) ?? optionsProblem(forms?.u2pickOptions, options);
  const problem = !mode
    ? null
    : !offer || timer === null || (cardMode && !cardRules)
      ? "Loading the setup…"
      : mode.cardGame
        ? quoteProblem
        : mode.custom
          ? customProblem
          : sports.problem;

  function pickMode(next: ModeDef) {
    setMode(next);
    setAbout(false);
    sports.startMode(next, forGame, closedLeaguesFor(next.id));
  }

  // The U2Pick tab opens U2Pick's setup, until the player backs out of it to every mode.
  const enterU2pick = useLatest(() => u2pickMode && pickMode(u2pickMode));
  useEffect(() => {
    if (!open || mode || checking || seed || start !== "u2pick" || listModes || !u2pickOpen) return;
    enterU2pick.current();
  }, [open, mode, checking, seed, start, listModes, u2pickOpen, enterU2pick]);
  // The card games the table can deal now, pinned above the suggested bets.
  const cardGames = MODES.filter(
    (m) => m.cardGame && (availability?.get(m.id) ?? false) && !modeReason(table, m.id),
  );

  // Once the setup and the game's data have loaded, filled-in terms open on the preview if they still work. If not, a
  // resent bet's toast says so and the mode starts over with an empty setup; a typed bet stays on its setup, which
  // shows the problem. (The table's own blocks aren't the terms' fault: the preview shows those.)
  // A card game's terms are its settings, which the server's quote judges.
  const termsProblem = mode?.cardGame
    ? quoteProblem
    : mode?.custom
      ? customProblem
      : sports.problem;
  const checkLoading =
    !offer ||
    timer === null ||
    (!!cardMode && (!cardRules || quote.isPending)) ||
    sports.ticker.isLoading ||
    sports.roster.isLoading ||
    sports.draftLoading;
  // Only once the check can be made; everything else is read as it is then.
  const check = useLatest({
    mode,
    termsProblem,
    lostGame: sports.lostGame,
    reset,
    pickMode,
    source: seed?.source,
  });
  useEffect(() => {
    const { mode, termsProblem, lostGame, reset, pickMode, source } = check.current;
    if (!checking || !mode || checkLoading) return;
    setChecking(null);
    if (!termsProblem) {
      setPreviewing(true);
      return;
    }
    if (source === "typed") return;
    toast.error(
      lostGame
        ? "That game isn't taking bets anymore. Set the bet up again."
        : "That bet's setup isn't available anymore. Set it up again.",
    );
    reset();
    pickMode(mode);
  }, [checking, checkLoading, check]);

  // When the preview opened: its clock starts fresh each time.
  const [previewedAt, setPreviewedAt] = useState(0);
  useEffect(() => {
    if (previewing) setPreviewedAt(Date.now());
  }, [previewing]);

  const previewBet: Bet = useMemo(
    () =>
      previewBetFrom({
        id: "00000000-0000-4000-8000-000000000000",
        terms: {
          ...(sports.previewTerms() ?? {
            modeId: "u2pick" as const,
            config: {},
            question: question.trim() || "Your question shows up here",
            choices: filledOptions(options),
          }),
          settledBy,
        },
        tableId: table.id,
        proposerId: user.id,
        wagerCents: wager,
        windowSec: timer ?? 0,
        at: previewedAt,
      }),
    [previewedAt, table.id, user.id, question, options, wager, timer, settledBy, sports],
  );

  /** Reports what came of the typed bet being set up, if any (once), for the bet entry log. */
  function endTyped(step: "sent" | "edited" | "backed_out") {
    const entry = typedEntry.current;
    if (!entry) return;
    showNotes([]);
    typedEntry.current = null;
    setReadings([]);
    // Only a log line: a failure changes nothing for the player.
    reportBetBoxStep(table.id, entry.id, step).catch(() => {});
  }

  /** Shows a reading's notes as toasts, in place of the last reading's. */
  function showNotes(notes: readonly string[]) {
    for (const id of noteToasts.current) toast.dismiss(id);
    noteToasts.current = notes.map((note) => toast(note));
  }

  /** A typed bet read by the server: it fills the form and lands where the reading says, with its notes as toasts. */
  function land(reading: BetBoxReading) {
    if (!reading.fill) return;
    endTyped("backed_out");
    typedEntry.current = { id: reading.entryId, edited: false };
    setReadings(reading.alternative ? [reading.fill, reading.alternative] : [reading.fill]);
    setGiven(seedFromFill(reading.entryId, reading.fill));
    showNotes(reading.fill.notes);
  }

  /** A suggested ticket's Edit button: its mode's setup, filled in from what the ticket shows. */
  /** A suggested ticket handed to the sheet: its send arrow opens Preview, its Edit the setup. */
  function handOver(
    item: SuggestedBet,
    wagerCents: number,
    windowSec: number,
    land: "preview" | "setup",
  ) {
    endTyped("backed_out");
    setGiven(seedFromSuggestion(item, wagerCents, windowSec, ++handovers.current, land));
    setReturnTo(item.suggestionId);
  }

  /**
   * Back from a mode's setup to the tabs; a suggested bet's link goes with it (another mode is set up afresh). On the
   * U2Pick tab, back goes to every mode.
   */
  function backToStart() {
    endTyped("backed_out");
    if (seed?.source === "suggested") setGiven(null);
    if (start === "u2pick") setListModes(true);
    setMode(null);
  }

  /** The switch row: the other close reading, filled in on its own setup. Counts as an edit. */
  function switchReading(modeId: string) {
    const fill = readings.find((f) => f.mode === modeId);
    const entry = typedEntry.current;
    if (!fill || !entry) return;
    entry.edited = true;
    setGiven(seedFromFill(entry.id, fill));
    showNotes(fill.notes);
  }

  /** The player touched the typed bet's setup (a click, a key or typing in it): sending it then counts as edited. */
  function touched(event: SyntheticEvent) {
    if (event.type === "keydown" && ["Tab", "Shift"].includes((event as KeyboardEvent).key)) return;
    if (typedEntry.current) typedEntry.current.edited = true;
  }

  function reset() {
    endTyped("backed_out");
    setGiven(null);
    setReturnTo(null);
    setMode(null);
    setQuestion("");
    setOptions(["Yes", "No"]);
    setSettledBy("hosts");
    setWager(null);
    setTimer(null);
    setPreviewing(false);
    setAbout(false);
    sports.reset();
    setRules(null);
    setHoldemRules(null);
    setChecking(null);
  }

  function submit() {
    if (!mode || problem || block || busy || timer === null) return;
    if (typedEntry.current) endTyped(typedEntry.current.edited ? "edited" : "sent");
    // A suggested bet sent in its own mode stays linked to its suggestion.
    const link =
      seed?.source === "suggested" && seed.modeId === mode.id && seed.suggestionId
        ? { suggestionId: seed.suggestionId }
        : {};
    if (mode.cardGame) {
      if (mode.cardGame === "holdem" && holdemRules)
        actions.start({
          kind: "propose-holdem",
          tableId: table.id,
          rules: holdemRules,
          wagerCents: wager,
          durationSec: timer,
          ...link,
        });
      else if (mode.cardGame === "jackblack" && rules)
        actions.start({
          kind: "propose-jackblack",
          tableId: table.id,
          rules,
          wagerCents: wager,
          durationSec: timer,
          ...link,
        });
      onOpenChange(false);
      reset();
      return;
    }
    const sportsProposal = sports.proposal(wager, timer);
    if (sportsProposal) {
      actions.start({
        kind: "propose-sports",
        tableId: table.id,
        proposal: { ...sportsProposal, ...link },
      });
      onOpenChange(false);
      reset();
      return;
    }
    actions.start({
      kind: "propose",
      tableId: table.id,
      proposal: {
        question: question.trim(),
        choices: filledOptions(options),
        wagerCents: wager,
        durationSec: timer,
        settledBy,
      },
    });
    onOpenChange(false);
    reset();
  }

  return (
    <Sheet
      open={open}
      onOpenChange={(next) => {
        onOpenChange(next);
        if (!next) reset();
      }}
    >
      <SheetContent side="right" className="flex w-full flex-col gap-0 p-0 sm:max-w-lg">
        <SheetHeader className="border-b px-5 py-4 text-left">
          {/* The back arrow in its own column, so the line under the title starts where the title does, left-aligned. */}
          <div className="grid grid-cols-[auto_minmax(0,1fr)] items-center gap-x-2 gap-y-1">
            {(mode || about) && (
              <Button
                variant="ghost"
                size="icon"
                className="-ml-2 size-8"
                onClick={() => {
                  if (about) setAbout(false);
                  else if (previewing) setPreviewing(false);
                  else backToStart();
                }}
                aria-label={
                  !mode
                    ? "Back"
                    : about || previewing
                      ? "Back to setup"
                      : start === "u2pick"
                        ? "Back to modes"
                        : `Back to ${START_LABELS[start]}`
                }
              >
                <ArrowLeft />
              </Button>
            )}
            <div
              className={cn(
                "flex min-w-0 items-center gap-2",
                mode || about ? "col-start-2" : "col-span-2",
              )}
            >
              <SheetTitle className="font-display text-2xl font-extrabold uppercase">
                {previewing ? "Preview" : mode ? mode.name : "Propose a bet"}
              </SheetTitle>
              {/* A mode's (i) shows how it works; before one is chosen, the open tab's (i) says what it's for. */}
              {!previewing && !checking && (
                <Button
                  variant="ghost"
                  size="icon"
                  className={cn("size-8", about ? "text-primary" : "text-muted-foreground")}
                  onClick={() => setAbout((open) => !open)}
                  aria-label={mode ? `How ${mode.name} works` : `About ${START_LABELS[start]}`}
                  aria-pressed={about}
                >
                  <Info />
                </Button>
              )}
            </div>
            <SheetDescription
              className={cn(
                mode || about ? "col-start-2" : "col-span-2",
                !mode && !askedGame && "sr-only",
              )}
            >
              {mode
                ? mode.tagline
                : askedGame
                  ? `Choose a mode for ${askedGame.away.abbreviation} @ ${askedGame.home.abbreviation}.`
                  : "Choose a mode to set up a bet."}
            </SheetDescription>
          </div>
        </SheetHeader>

        <ScrollContainer
          key={previewing ? "preview" : about ? "about" : (mode?.id ?? "modes")}
          ref={setScrollRoot}
          isVisible={false}
          className={cn(
            "min-h-0 flex-1 px-5 py-5",
            !mode && !about && onFeed && "snap-y snap-proximity",
          )}
        >
          {checking ? null : about ? (
            mode ? (
              <ModeInfo mode={mode} />
            ) : (
              <StartInfo start={start} tips={typing?.tips} />
            )
          ) : previewing ? (
            // Exactly what Details will show once it's sent, minus who's joined (owner decision, 2026-12-09).
            <div className="space-y-4">
              <BetDetailsBody
                bet={previewBet}
                table={table}
                preview={{ live: sports.previewLiveStats() }}
              />
            </div>
          ) : !mode ? (
            <div className="space-y-5">
              {starts.length > 1 && (
                // The top snap point: it holds the feed at the top while tickets load in (without one, the browser
                // snaps to a ticket further down, and the end of the list keeps loading pages).
                <div className="snap-start scroll-mt-5">
                  <SegmentedTabs<Start>
                    size="sm"
                    ariaLabel="How to start a bet"
                    tabs={starts}
                    value={start}
                    onChange={(next) => {
                      startChosen.current = true;
                      if (next === "u2pick") setListModes(false);
                      setStart(next);
                    }}
                  />
                </div>
              )}
              {onFeed ? (
                <>
                  {cardGames.length > 0 && (
                    <div className="grid grid-cols-2 gap-2.5">
                      {cardGames.map((m) => {
                        const Icon = m.icon;
                        return (
                          <Button
                            key={m.id}
                            variant="outline"
                            className="h-auto justify-start gap-2.5 whitespace-normal rounded-xl bg-surface p-3 text-left hover:border-primary"
                            onClick={() => pickMode(m)}
                          >
                            <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-primary/15 text-primary">
                              <Icon className="size-5" />
                            </span>
                            <span className="min-w-0">
                              <span className="block font-display text-lg font-bold uppercase leading-6">
                                {m.name}
                              </span>
                              <span className="block text-xs text-muted-foreground">
                                Deal a game
                              </span>
                            </span>
                          </Button>
                        );
                      })}
                    </div>
                  )}
                  <SuggestedFeed
                    feed={feed}
                    filters={filters}
                    table={table}
                    offer={offer}
                    scrollRoot={scrollRoot}
                    onOpen={handOver}
                    returnTo={returnTo}
                  />
                </>
              ) : start === "type" ? (
                <BetBox table={table} offer={offer} filters={filters} onReading={land} />
              ) : !(listModes || forGame || (offer && !u2pickOpen)) ? null : (
                <ModeGrid
                  modes={forGame ? gameModes : MODES}
                  table={table}
                  availability={availability}
                  leagues={leaguesByMode}
                  levels={levelsByMode}
                  onPick={pickMode}
                />
              )}
            </div>
          ) : (
            <NeedsContext.Provider value={needs}>
              <div
                className="space-y-6"
                onClickCapture={touched}
                onKeyDownCapture={touched}
                onInputCapture={touched}
              >
                {readings.length === 2 && readings.some((f) => f.mode === mode.id) && (
                  <SegmentedTabs<string>
                    size="sm"
                    ariaLabel="Which bet you meant"
                    tabs={readings.map((f) => ({
                      id: f.mode,
                      label: MODES.find((m) => m.id === f.mode)?.name ?? f.mode,
                    }))}
                    value={mode.id}
                    onChange={switchReading}
                  />
                )}
                {mode.cardGame === "jackblack" ? (
                  rules &&
                  jackblackSettings && (
                    <JackblackSetup
                      rules={rules}
                      settings={jackblackSettings}
                      onChange={setRules}
                    />
                  )
                ) : mode.cardGame === "holdem" ? (
                  holdemRules &&
                  holdemSettings && (
                    <HoldemSetup
                      rules={holdemRules}
                      settings={holdemSettings}
                      onChange={setHoldemRules}
                    />
                  )
                ) : sports.sportsMode ? (
                  <SportsSetup draft={sports} />
                ) : (
                  <U2PickEditor
                    question={question}
                    onQuestionChange={setQuestion}
                    options={options}
                    onOptionsChange={setOptions}
                    settledBy={settledBy}
                    onSettledByChange={setSettledBy}
                  />
                )}

                <Section
                  need={["wager"]}
                  label={
                    mode.cardGame === "jackblack"
                      ? "Ante (points a hand)"
                      : mode.cardGame === "holdem"
                        ? "Big blind (points)"
                        : "Wager (points each)"
                  }
                >
                  <div className="space-y-3">
                    <ValueSlider
                      value={wager}
                      min={0}
                      max={offer?.wagerCents.max ?? 0}
                      step={10}
                      format={(v) => formatCents(v)}
                      sliderLabel="Wager in points"
                      note={wager === 0 ? "(4fun)" : undefined}
                      onChange={setWager}
                    />
                    {mode.cardGame === "jackblack" && !forFun && rules && (
                      <JackblackWorstCase rules={rules} quote={quote.data} />
                    )}
                    {mode.cardGame === "holdem" && !forFun && holdemRules && holdemSettings && (
                      <HoldemWorstCase
                        rules={holdemRules}
                        settings={holdemSettings}
                        bigBlindCents={wager}
                        quote={quote.data}
                      />
                    )}
                  </div>
                </Section>

                <Section label={mode.cardGame ? "Join window" : "Pick window"} need={["window"]}>
                  <SegmentedTabs<string>
                    size="sm"
                    ariaLabel={mode.cardGame ? "Join window" : "Pick window"}
                    tabs={windows.map((sec) => ({ id: String(sec), label: windowLabel(sec) }))}
                    value={String(timer)}
                    onChange={(v) => setTimer(Number(v))}
                  />
                </Section>
              </div>
            </NeedsContext.Provider>
          )}
        </ScrollContainer>

        {about && (
          <div className="border-t bg-sidebar p-4" data-toast-above>
            <Button variant="outline" size="lg" className="w-full" onClick={() => setAbout(false)}>
              <ArrowLeft /> {mode ? "Back to setup" : "Back"}
            </Button>
          </div>
        )}
        {mode && !about && !checking && (
          <div className="space-y-2 border-t bg-sidebar p-4" data-toast-above>
            {(problem ?? block) && (
              <p className="text-center text-xs text-muted-foreground">{problem ?? block}</p>
            )}
            <Button
              variant="hero"
              size="lg"
              className="w-full"
              onClick={() => (previewing || mode.cardGame ? submit() : setPreviewing(true))}
              disabled={!!problem || !!block || ((previewing || !!mode.cardGame) && busy)}
            >
              {mode.cardGame ? (
                <>
                  <Send /> Open the table
                </>
              ) : previewing ? (
                <>
                  <Send /> Send {forFun ? "4fun" : `${formatCents(wager)} pts`}
                </>
              ) : (
                <>
                  <Eye /> Preview
                </>
              )}
            </Button>
          </div>
        )}
      </SheetContent>
    </Sheet>
  );
}

/**
 * The focused bet in the middle of the table's felt: its hero (mode, wager, question), a sports bet's scoreboard and its mode's
 * stage under it (`MODE_VIEWS`), the one live thing about it right now. Picking and calling happen on its ticket,
 * opened from under the felt; a card game is also played from the felt's bottom row (`useFeltGameControls`). The
 * server's projection decides everything shown; nothing here re-derives a rule.
 */
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { motion, useReducedMotionConfig } from "motion/react";
import { formatCents } from "@/lib/money";
import type { Bet } from "@/features/bets/api";
import { MODES, cardSettingsOf, isCardGame, useProposalOptions } from "@/features/bets/modes";
import { rulesFromConfig } from "@/features/bets/jackblack";
import { useBetGame } from "@/features/bets/live-stats";
import { tickerStatus } from "@/features/sports";
import { useUser } from "@/features/people";
import { type FeltTier, leaner } from "@/features/bets/felt-tier";
import { MODE_VIEWS } from "./mode-views";
import { BetHero } from "./widgets/bet-hero";
import { Scoreboard } from "./widgets/scoreboard";

/**
 * The middle of the felt. Spacing is the stack's (`gap-2`, `sm:gap-3`): the hero and the stage bring no outer margins
 * (owner decision, 2026-12-09). Its look is the felt's (`tier`), set as `data-felt-tier` for the widgets' `compact:`
 * and `tight:` styles. When its content doesn't fit, a sports bet's live stats go first (`data-felt-stats="hidden"`:
 * the sides matter most, and the ticket and Details still track the stats; owner decision, 2026-12-19), then the look
 * gets leaner (`useLeanerOnOverflow`). It shows in one
 * piece (owner decision, 2026-12-10): held hidden until the scoreboard and the stage's data are in (`useHeldUntil`),
 * then faded in quickly, so nothing arrives late and pushes the rest up.
 */
export function FeltCenter({
  bet,
  tier,
  roomy = false,
  onPick,
  onDetails,
}: {
  bet: Bet;
  /** The felt's look for its size. */
  tier: FeltTier;
  /** A big phone's felt: the hero and the stage a size up (`sm` already is). */
  roomy?: boolean;
  /** While you can pick a side of a pick bet: asks to confirm the tapped side. */
  onPick?: ((choice: string) => void) | undefined;
  /** Opens the bet's details (the circled i after its question). */
  onDetails?: (() => void) | undefined;
}) {
  const user = useUser();
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  // The felt mounts a new middle for each bet, so the mode (and so these hooks) never changes under it.
  const { Stage, useStageLoading } = MODE_VIEWS[bet.modeId];
  const { game, loading: gameLoading } = useBetGame(bet);
  const stageLoading = useStageLoading(bet, user);
  const ready = useHeldUntil(!gameLoading && !stageLoading);
  const reduced = !!useReducedMotionConfig();
  const { ref, shown, statsHidden } = useLeanerOnOverflow(tier, `${bet.id}:${bet.status}`);
  const holdem = bet.modeId === "holdem";
  const stackBigBlinds = cardSettingsOf(useProposalOptions(holdem), "holdem")?.stackBigBlinds;
  return (
    <motion.div
      ref={ref}
      data-felt-tier={shown}
      data-felt-stats={statsHidden ? "hidden" : undefined}
      // Laid out (and fitted) while hidden, so it's already settled when it shows.
      initial={{ opacity: 0 }}
      animate={{ opacity: ready ? 1 : 0 }}
      transition={{ duration: reduced ? 0 : 0.18, ease: "easeOut" }}
      inert={!ready}
      aria-busy={!ready}
      className="flex max-h-full min-h-0 w-full flex-col items-center gap-2 text-center compact:gap-1.5 sm:gap-3"
    >
      <BetHero
        // Refit the question at each look's size.
        key={shown}
        icon={mode.icon}
        mode={mode.name}
        wager={wagerLine(bet, stackBigBlinds)}
        // A card game's question is its name; its stage says the rest. Jackblack's line is its doubling rule.
        question={heroLine(bet)}
        large={roomy && shown === "full"}
        onDetails={onDetails}
      />
      {game && (
        <Scoreboard
          away={game.away}
          home={game.home}
          status={tickerStatus(game)}
          live={game.status === "LIVE"}
        />
      )}
      <Stage bet={bet} roomy={roomy && shown === "full"} onPick={onPick} />
    </motion.div>
  );
}

/** Longest the middle stays hidden for slow data: past it, it shows with what it has. */
const MAX_HOLD_MS = 1500;

/** True once `loaded` first is (or `MAX_HOLD_MS` has passed); it stays true, so a later refetch never hides it again. */
function useHeldUntil(loaded: boolean) {
  const [ready, setReady] = useState(loaded);
  if (loaded && !ready) setReady(true);
  useEffect(() => {
    if (ready) return;
    const timer = setTimeout(() => setReady(true), MAX_HOLD_MS);
    return () => clearTimeout(timer);
  }, [ready]);
  return ready;
}

/**
 * What the middle drops while its content overflows the room the felt gives it (a long question, long sides, live
 * stats): first a sports bet's live stats, then one look at a time down to `tight`. Measured before paint and again as
 * the content changes (live numbers arriving); a new bet or status, or a new felt look, starts over.
 */
function useLeanerOnOverflow(tier: FeltTier, resetKey: string) {
  const ref = useRef<HTMLDivElement>(null);
  const [shown, setShown] = useState(tier);
  const [statsHidden, setStatsHidden] = useState(false);
  const [key, setKey] = useState(`${tier}:${resetKey}`);
  if (key !== `${tier}:${resetKey}`) {
    setKey(`${tier}:${resetKey}`);
    setShown(tier);
    setStatsHidden(false);
  }
  useLayoutEffect(() => {
    const el = ref.current;
    const box = el?.parentElement;
    if (!el || !box) return;
    const check = () => {
      // Against the room the felt gives it, not its own box (which may grow with its content): taller than the room,
      // or its last part (the sides) reaching past the room's bottom edge, where the felt clips it.
      const last = el.lastElementChild;
      const clipped =
        last !== null &&
        last.getBoundingClientRect().bottom > box.getBoundingClientRect().bottom + 1;
      if (el.scrollHeight <= box.clientHeight + 1 && !clipped) return;
      if (!statsHidden && el.querySelector(".felt-stats")) {
        setStatsHidden(true);
        return;
      }
      const next = leaner(shown);
      if (next) setShown(next);
    };
    check();
    if (typeof ResizeObserver === "undefined") return;
    const resized = new ResizeObserver(check);
    resized.observe(box);
    for (const child of el.children) resized.observe(child);
    const changed = new MutationObserver(check);
    changed.observe(el, { childList: true, subtree: true });
    return () => {
      resized.disconnect();
      changed.disconnect();
    };
  }, [shown, statsHidden, key]);
  return { ref, shown, statsHidden };
}

/**
 * The hero's second line (owner decisions, 2026-12-09): a pick bet's wager; Jackblack's ante; Hold'em's stack and
 * blinds (the wager is the big blind, the little blind half of it).
 */
function wagerLine(bet: Bet, stackBigBlinds: number | undefined) {
  if (bet.modeId === "jackblack")
    return bet.forFun ? "4fun" : `${formatCents(bet.wagerCents)} point ante`;
  if (bet.modeId === "holdem") {
    if (bet.forFun) return "4fun";
    const big = bet.wagerCents;
    const blinds = `${formatCents(big)}/${formatCents(Math.floor(big / 2))} point BB/LB`;
    return stackBigBlinds === undefined
      ? blinds
      : `${formatCents(big * stackBigBlinds)} point stack, ${blinds}`;
  }
  return bet.forFun ? "4fun" : `${formatCents(bet.wagerCents)} pts`;
}

/** The hero's big line: a pick bet's question; Jackblack's doubling rule; nothing for Hold'em (its board says it). */
function heroLine(bet: Bet) {
  if (bet.modeId === "jackblack")
    return `Doubling Down: ${rulesFromConfig(bet.config ?? {}).doubling ? "On" : "Off"}`;
  return isCardGame(bet.modeId) ? undefined : bet.question;
}

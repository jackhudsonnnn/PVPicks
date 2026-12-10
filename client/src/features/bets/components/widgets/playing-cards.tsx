import { useState } from "react";
import {
  AnimatePresence,
  motion,
  useReducedMotionConfig,
  type TargetAndTransition,
  type Transition,
} from "motion/react";
import { cn } from "@/lib/utils";
import { cardFace } from "@/features/bets/cards";

/**
 * Playing cards, the same on the table's felt and on tickets: white faces with black clubs and spades and red hearts
 * and diamonds, edged and shadowed so they stand out on a ticket's white paper and from each other when fanned (owner
 * decisions, 2026-12-09), backs striped in the theme green. "??" is a card face down.
 */

/**
 * One size scale for every card. The felt's sizes (`xs`, `md`, `fluid`) step up on wider screens, since the felt
 * grows with the screen; a ticket's are fixed, since a ticket is always the same width.
 */
export type CardSize = "xs" | "sm" | "md" | "lg" | "xl" | "fluid";

const BOX: Record<CardSize, string> = {
  xs: "h-7 w-5 rounded-sm sm:h-8 sm:w-6",
  sm: "h-8 w-6 rounded-md shadow-md",
  md: "h-9 w-6 rounded-sm shadow sm:h-11 sm:w-8",
  lg: "h-10 w-7 rounded-md shadow-md",
  xl: "h-14 w-10 rounded-md shadow-md",
  // A width to aim for that gives way (keeping the card's shape) when its row is narrower than its cards: the felt's
  // middle doesn't follow the screen's breakpoints.
  fluid: "aspect-[5/7] w-10 min-w-0 shrink rounded-md shadow-md sm:w-14",
};
/** Rank and suit sizes. */
const TEXT: Record<CardSize, [string, string]> = {
  xs: ["text-[10px] sm:text-[11px]", ""],
  sm: ["text-[10px]", "text-xs"],
  md: ["text-xs sm:text-sm", ""],
  lg: ["text-xs", "text-sm"],
  xl: ["text-sm", "text-base"],
  fluid: ["text-base sm:text-lg", ""],
};
const SMALL_BACK: readonly CardSize[] = ["xs", "sm", "md"];

const back = (size: CardSize) =>
  cn(
    "border border-white/40",
    SMALL_BACK.includes(size)
      ? "bg-[repeating-linear-gradient(45deg,color-mix(in_oklch,var(--color-primary)_80%,black)_0_2px,color-mix(in_oklch,var(--color-primary)_50%,black)_2px_4px)]"
      : "bg-[repeating-linear-gradient(45deg,color-mix(in_oklch,var(--color-primary)_80%,black)_0_3px,color-mix(in_oklch,var(--color-primary)_50%,black)_3px_6px)]",
  );

/** How a card arrives: motion's `initial`, `animate` and `transition`. None: it's simply there. */
export interface CardMotion {
  initial: TargetAndTransition | false;
  animate: TargetAndTransition;
  transition: Transition;
}

/** One card. `corner` puts the rank and suit in the top left, as on a card held in a fanned hand. */
export function PlayingCard({
  code,
  size,
  corner = false,
  motion: how,
  className,
}: {
  code: string;
  size: CardSize;
  corner?: boolean;
  motion?: CardMotion | undefined;
  className?: string;
}) {
  const face = code !== "??" ? cardFace(code) : null;
  const [rank, suit] = TEXT[size];
  return (
    <motion.span
      {...(how ?? { initial: false })}
      className={cn(
        "shrink-0",
        BOX[size],
        face
          ? cn(
              "flex flex-col bg-white font-bold leading-none shadow-md ring-1 ring-black/25",
              corner
                ? "items-start justify-start gap-0.5 px-[3px] pt-[3px]"
                : "items-center justify-center",
              rank,
              face.red ? "text-red-600" : "text-zinc-900",
            )
          : back(size),
        className,
      )}
      aria-label={face ? `${face.rank}${face.suit}` : "Face-down card"}
    >
      {face && (
        <>
          <span>{face.rank}</span>
          <span className={suit || undefined}>{face.suit}</span>
        </>
      )}
    </motion.span>
  );
}

/** The undealt deck: two backs stacked, an optional word under them. */
export function Deck({ label }: { label?: string }) {
  return (
    <span className="flex shrink-0 flex-col items-center gap-1">
      <span className="relative block h-14 w-10" aria-hidden>
        <span
          className={cn(
            "absolute inset-0 translate-x-1 translate-y-1 rounded-md shadow",
            back("xl"),
          )}
        />
        <span className={cn("absolute inset-0 rounded-md shadow-md", back("xl"))} />
      </span>
      {label && (
        <span className="font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
          {label}
        </span>
      )}
    </span>
  );
}

const EASE = [0.2, 0.8, 0.2, 1] as const;

/**
 * A row of cards: `cards` face up ("??" face down), and the rest of `slots` face down too (cards still to come), so a
 * board that hasn't been dealt shows nothing turned over. Only cards that arrive after it first shows are dealt (one
 * after another) or turned over, so a row that opens mid-hand just shows its cards. `fan` overlaps them as a hand
 * held ("tight" for a lot of them).
 */
export function CardRow({
  cards,
  slots = 0,
  size,
  fan = false,
}: {
  cards: string[];
  slots?: number;
  size: CardSize;
  fan?: boolean | "tight";
}) {
  const reduced = !!useReducedMotionConfig();
  // The cards before the latest change (null until one).
  const [seen, setSeen] = useState<{ key: string; before: string[] | null }>({
    key: cards.join(),
    before: null,
  });
  if (seen.key !== cards.join())
    setSeen({ key: cards.join(), before: seen.key ? seen.key.split(",") : [] });
  const before = reduced ? null : seen.before;
  const shownBefore = before ? Math.max(slots, before.length) : 0;
  const motionOf = (i: number, faceUp: boolean): CardMotion => {
    let initial: TargetAndTransition | false = false;
    let delay = 0;
    if (before && i >= shownBefore) {
      initial = { opacity: 0, y: -14, scale: 0.8 };
      delay = (i - shownBefore) * 0.09;
    } else if (before && faceUp && (before[i] === undefined || before[i] === "??")) {
      initial = { rotateY: 90 };
    }
    return {
      initial,
      animate: { opacity: 1, y: 0, scale: 1, rotateY: 0 },
      transition: { duration: 0.24, ease: EASE, delay },
    };
  };
  return (
    <span
      className={cn(
        "flex",
        fan
          ? cn(
              fan === "tight" ? "[&>*+*]:-ml-3" : "[&>*+*]:-ml-2.5",
              "[&>*]:shadow-[-1px_0_2px_rgb(0_0_0/0.35)]",
            )
          : size === "fluid"
            ? "max-w-full gap-1.5 px-px"
            : size === "md"
              ? "gap-1"
              : "gap-0.5",
      )}
      aria-label={`Cards: ${cards.join(" ") || "none yet"}`}
    >
      {/* Its own presence: an `AnimatePresence initial={false}` around it would otherwise block every card's
          entrance, not only on the first render. */}
      <AnimatePresence>
        {Array.from({ length: Math.max(slots, cards.length) }, (_, i) => {
          const code = cards[i] ?? "??";
          const faceUp = code !== "??";
          return (
            <PlayingCard
              key={`${i}${faceUp ? "f" : "b"}`}
              code={code}
              size={size}
              corner={!!fan}
              motion={motionOf(i, faceUp)}
            />
          );
        })}
      </AnimatePresence>
    </span>
  );
}

/**
 * A card dealt onto a ticket: it slides in from `from` (pixels from where it lands: the shoe or the deck) after
 * `delay`, or turns over where it lies when there's no `from`.
 */
export function DealtCard({
  code,
  size,
  from,
  delay = 0,
}: {
  code: string;
  size: CardSize;
  from?: { x: number; y: number } | undefined;
  delay?: number;
}) {
  const reduced = !!useReducedMotionConfig();
  return (
    <PlayingCard
      code={code}
      size={size}
      motion={{
        initial: reduced
          ? false
          : from
            ? { x: from.x, y: from.y, rotate: -25, opacity: 0, scale: 0.7 }
            : { rotateY: 90, opacity: 0 },
        animate: { x: 0, y: 0, rotate: 0, rotateY: 0, opacity: 1, scale: 1 },
        transition: { type: "spring", stiffness: 260, damping: 26, delay },
      }}
    />
  );
}

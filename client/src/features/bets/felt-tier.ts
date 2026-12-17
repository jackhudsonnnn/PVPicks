/**
 * How much the table's felt has room for, from the felt's own measured height (not the screen's, which also has to
 * fit the header, the sidebar and the split view): one of three looks (owner decision, 2026-12-10).
 *
 * - `full`: everything at its normal size (an iPhone mini and up, tablets, desktops).
 * - `compact`: thinner middle widgets (`compact:` styles) and shorter seat picks.
 * - `tight`: an SE-class phone, or a phone on its side: smaller seats, fewer seats at a pick bet, no picks under the
 *   seats, and the leanest middle (`tight:` styles, which come on top of `compact:`).
 *
 * The thresholds are the felt's height in px (`FELT_TIER_HEIGHTS`), checked against seat and middle overlap at phone
 * sizes (`docs/site/frontend.md`, "Sizes").
 */
export type FeltTier = "full" | "compact" | "tight";

const ORDER: readonly FeltTier[] = ["full", "compact", "tight"];

/** The shortest felt (its stadium's height, px) for each look; anything shorter is `tight`. */
const FELT_TIER_HEIGHTS = { full: 400, compact: 300 } as const;

/** The look for a felt this tall. */
export function feltTier(height: number): FeltTier {
  return height >= FELT_TIER_HEIGHTS.full
    ? "full"
    : height >= FELT_TIER_HEIGHTS.compact
      ? "compact"
      : "tight";
}

/** The next leaner look, or null at `tight`. */
export function leaner(tier: FeltTier): FeltTier | null {
  return ORDER[ORDER.indexOf(tier) + 1] ?? null;
}

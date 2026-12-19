/**
 * The screen sizes the app lays out by, for `useMediaQuery` (owner decision, 2026-12-10: one named set, nothing
 * ad hoc). They mirror the CSS breakpoints in styles.css; `docs/site/frontend.md` ("Sizes") has the whole table. The
 * table's felt sizes itself from its own height instead (`FeltTier` in features/bets).
 */

/** Tailwind's `lg` (1024px): a small laptop. Home's tickets sit beside the tables; the table cards stack in a box. */
export const LG_UP = "(min-width: 64rem)";

/** The `nav` breakpoint (1100px): the desktop sidebar instead of the phone header and tab bar. */
export const NAV_SIDEBAR = "(min-width: 68.75rem)";

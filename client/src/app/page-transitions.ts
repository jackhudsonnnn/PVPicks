/**
 * Page change transitions (the browser's View Transitions, started by the router; styles in `styles.css`, "Page
 * transitions"). Only the page moves; the sidebar, bars and score strip stay put. The kind says which way:
 *
 * - `tab-left` / `tab-right`: between the main tabs, sliding the way the tab bar runs, as if swiping across it;
 * - `deeper` / `back`: into a table, the game page or an archive and back out, the new page rising into place or
 *   the old one settling away;
 * - `swap`: anything else that changes the page (one table to another), a quick crossfade.
 *
 * A change that stays on the same page (a search like `?game=` or `?tab=`) doesn't transition, nor does anything
 * with reduced motion on (the `reduce-motion` class follows the app setting and the device's).
 */

/** The main tabs in tab bar order (the shell's `NAV`). */
const TABS = ["/tickets", "/friends", "/", "/how-to-play", "/preferences"];

/** Pages one step in from the tabs. */
const DEEPER = [/^\/tables\/[^/]+\/?$/, /^\/archives\/[^/]+\/?$/, /^\/games\/?$/];

export type PageTransition = "tab-left" | "tab-right" | "deeper" | "back" | "swap";

const tabOf = (path: string) => TABS.indexOf(path.length > 1 ? path.replace(/\/$/, "") : path);
const isDeeper = (path: string) => DEEPER.some((page) => page.test(path));

/** How to move from one path to another, or null to switch without a transition. */
export function pageTransition(from: string | undefined, to: string): PageTransition | null {
  if (from === undefined || from === to) return null;
  const fromTab = tabOf(from);
  const toTab = tabOf(to);
  if (fromTab >= 0 && toTab >= 0) return toTab > fromTab ? "tab-right" : "tab-left";
  if (isDeeper(to) && !isDeeper(from)) return "deeper";
  if (isDeeper(from) && !isDeeper(to)) return "back";
  return "swap";
}

/** The router's `defaultViewTransition`: the transition's type, or false to skip it. */
export const viewTransition = {
  types: ({
    fromLocation,
    toLocation,
  }: {
    fromLocation?: { pathname: string };
    toLocation: { pathname: string };
  }): string[] | false => {
    if (document.documentElement.classList.contains("reduce-motion")) return false;
    const kind = pageTransition(fromLocation?.pathname, toLocation.pathname);
    return kind ? [kind] : false;
  },
};

let rendered: string | null = null;
let waiting: { path: string; done: () => void }[] = [];

/** The shell calls this when it has rendered a path, so a transition waiting on that page can capture it. */
export function pageRendered(path: string) {
  rendered = path;
  const ready = waiting.filter((w) => w.path === path);
  waiting = waiting.filter((w) => w.path !== path);
  ready.forEach((w) => w.done());
}

/**
 * Resolves once the shell has rendered `path`, or after `ms` regardless, so a slow or skipped render never holds up
 * the navigation (the browser freezes the screen while a transition waits).
 */
export function untilRendered(path: string, ms = 300): Promise<void> {
  if (rendered === path) return Promise.resolve();
  return new Promise((resolve) => {
    const entry = { path, done: () => resolve() };
    waiting.push(entry);
    setTimeout(() => {
      waiting = waiting.filter((w) => w !== entry);
      resolve();
    }, ms);
  });
}

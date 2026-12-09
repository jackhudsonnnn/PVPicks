import { useLayoutEffect, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { BookOpen, LogOut, SlidersHorizontal, Ticket, Users } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Logo } from "@/components/logo";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { SidebarTables, myBalanceKey, useMyBalance } from "@/features/tables";
import { useHasTickets } from "@/features/bets";
import type { User } from "@/features/people";
import { ScoreTicker } from "@/features/sports";
import { useRealtimeFeed, useRealtimeStatus } from "@/lib/realtime";
import { settlementsFeed } from "@/lib/realtime-connection";
import { userKey } from "@/lib/query-keys";
import { useDevAvailable } from "@/features/devdata";
import { DevLinks } from "./dev-links";
import { pageRendered } from "./page-transitions";

/** Custom SVG Icon for Home that inherits parent text color via fill="currentColor" */
function HomeSvgIcon({ className }: { className?: string }) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 1000 1000"
      fill="currentColor"
      className={className}
    >
      {/* Main Upper P-Shape */}
      <path
        d="
        M 10,800
        L 235,535
        C 265,500 305,480 355,480
        L 740,480
        C 790,480 830,445 830,400
        C 830,355 790,320 740,320
        L 240,320
        C 210,320 185,330 168,348
        C 172,328 182,308 198,288
        L 285,185
        C 312,153 345,140 390,140
        L 790,140
        C 905,140 990,235 990,355
        C 990,475 905,570 790,570
        L 365,570
        C 335,570 312,582 292,606
        L 206,800
        Z
      "
      />
      {/* Bottom Right Accent Bar */}
      <path
        d="
        M 300,800
        L 395,688
        C 418,660 448,648 485,648
        L 865,648
        C 890,648 910,640 924,625
        C 918,645 906,665 890,685
        L 835,750
        C 812,778 782,800 740,800
        Z
      "
      />
    </svg>
  );
}

const NAV = [
  { to: "/tickets", label: "Tickets", short: "Tickets", icon: Ticket },
  { to: "/friends", label: "Friends", short: "Friends", icon: Users },
  { to: "/", label: "Home", short: "", icon: HomeSvgIcon },
  { to: "/how-to-play", label: "Guide", short: "Guide", icon: BookOpen },
  { to: "/preferences", label: "Preferences", short: "Prefs", icon: SlidersHorizontal },
];

const NO_TICKETS = "Tickets show up once a bet starts at one of your tables.";

const isActive = (pathname: string, to: string) =>
  to === "/" ? pathname === "/" : pathname.startsWith(to);

/**
 * Your balance: every table's balance plus the net of your open settle-ups, positive when you're up. A host settle
 * moves points from a table into settle-ups, so it doesn't change this. The personal feed's `balance.changed`
 * refreshes it when a bet you're in locks or resolves; the settlements feed when a settle-up changes.
 */
function PointsPill({ user }: { user: User }) {
  const queryClient = useQueryClient();
  useRealtimeFeed(settlementsFeed, () => {
    void queryClient.invalidateQueries({ queryKey: userKey(user.id, "settlements") });
    void queryClient.invalidateQueries({ queryKey: myBalanceKey(user.id) });
  });
  const net = useMyBalance(user.id).data;
  const label = net === undefined ? "–" : formatCents(net, true);
  return (
    <Link
      to="/friends"
      aria-label={`Your balance, ${label} points. View settle-ups`}
      title="Your balance across every table and open settle-ups. Tap to see settle-ups"
      className="flex items-center gap-2 rounded-full border bg-surface px-3 py-1 transition-colors hover:border-primary/60 hover:bg-surface-raised"
    >
      <span
        className={cn(
          "scoreboard text-lg leading-none",
          net !== undefined && net > 0n
            ? "text-primary"
            : net !== undefined && net < 0n
              ? "text-loss"
              : "text-muted-foreground",
        )}
      >
        {label}
      </span>
      <span className="font-mono text-[10px] uppercase tracking-widest text-muted-foreground">
        pts
      </span>
    </Link>
  );
}

function LiveStatus() {
  const status = useRealtimeStatus();
  if (!status) return null;
  return (
    <span
      role="status"
      className="font-mono text-[10px] uppercase tracking-widest text-muted-foreground"
    >
      {status === "live" ? "Live" : "Reconnecting…"}
    </span>
  );
}

function SignOutButton({ onSignOut, busy }: { onSignOut: () => void; busy: boolean }) {
  return (
    <Button
      size="icon"
      variant="ghost"
      onClick={onSignOut}
      disabled={busy}
      aria-label="Sign out"
      title="Sign out"
    >
      <LogOut />
    </Button>
  );
}

/**
- The signed-in frame: a sidebar on desktop (navigation, your tables and requests, net points), a top bar and bottom tab bar on
- phones, and the score ticker everywhere except a table page and the game page (which lists the same games).
 */
export function AppShell({
  user,
  pathname,
  expire,
  onSignOut,
  signingOut,
  children,
}: {
  user: User;
  pathname: string;
  expire: () => void;
  onSignOut: () => void;
  signingOut: boolean;
  children: ReactNode;
}) {
  const isTable = pathname.startsWith("/tables/");
  // Lets a page transition capture the new page once it's on screen (app/page-transitions.ts).
  useLayoutEffect(() => pageRendered(pathname), [pathname]);
  // The game page lists the ticker's games itself, so the strip would only repeat them. On a table page a game in it
  // proposes on that game at this table.
  const showTicker = pathname !== "/games";
  const tableId = isTable ? pathname.split("/")[2] : undefined;
  const devAvailable = useDevAvailable(user.id);
  const devActive = isActive(pathname, "/dev");
  // Tickets stays greyed out until there's a bet at one of your tables.
  const hasTickets = useHasTickets(user.id);
  const off = (to: string) => to === "/tickets" && !hasTickets && !isActive(pathname, to);
  return (
    <div
      className={cn(
        // Never wider than the screen: a sideways scroll lets phones zoom out and shift the page.
        "min-h-dvh overflow-x-clip bg-field [--app-bottom-height:4rem] nav:[--app-bottom-height:0rem]",
        // Phones: the score strip (2.5rem) over the top bar (3.5rem), but a table page has no top bar, so the felt gets
        // the height (owner decision, 2026-12-08). Wider screens have no top bar, only the strip.
        !showTicker
          ? "[--app-top-height:3.5rem] nav:[--app-top-height:0rem]"
          : isTable
            ? "[--app-top-height:2.5rem]"
            : "[--app-top-height:6rem] nav:[--app-top-height:2.5rem]",
      )}
    >
      <aside className="vt-side fixed inset-y-0 left-0 z-30 hidden w-64 flex-col border-r bg-sidebar nav:flex">
        <div className="flex h-16 shrink-0 items-center justify-between pl-5 pr-3">
          <Logo badge={devAvailable && <DevLinks active={devActive} />} />
          <SignOutButton onSignOut={onSignOut} busy={signingOut} />
        </div>
        <nav aria-label="Main" className="flex shrink-0 flex-col gap-1 px-3 py-2">
          {NAV.map(({ to, label, icon: Icon }) => {
            const active = isActive(pathname, to);
            const isHome = to === "/";
            if (off(to))
              return (
                <span
                  key={to}
                  aria-disabled="true"
                  title={NO_TICKETS}
                  className="flex cursor-not-allowed items-center gap-3 rounded-lg px-3 py-2.5 text-sm font-semibold text-muted-foreground opacity-50"
                >
                  <Icon className="size-4" />
                  {label}
                </span>
              );
            return (
              <Link
                key={to}
                to={to}
                aria-current={active ? "page" : undefined}
                className={cn(
                  "flex items-center gap-3 rounded-lg px-3 py-2.5 text-sm font-semibold transition-colors",
                  active
                    ? "bg-sidebar-accent text-foreground"
                    : isHome
                      ? "text-foreground hover:bg-sidebar-accent/60"
                      : "text-muted-foreground hover:bg-sidebar-accent/60 hover:text-foreground",
                )}
              >
                <Icon
                  className={cn(
                    "size-4",
                    active ? "text-primary" : isHome ? "text-foreground" : "",
                  )}
                />
                {label}
              </Link>
            );
          })}
        </nav>
        <SidebarTables user={user} pathname={pathname} expire={expire} />
        <div className="mt-auto shrink-0 border-t p-4">
          <div className="flex items-center justify-between gap-2">
            <PointsPill user={user} />
            <LiveStatus />
          </div>
          <p className="mt-2 text-[11px] leading-snug text-muted-foreground">
            Your balance across every table and open settle-ups. Points are only a score.
          </p>
          <p className="mt-2 truncate text-xs text-muted-foreground">
            Signed in as {user.username}
          </p>
        </div>
      </aside>

      <div className="vt-top sticky top-0 z-30 nav:ml-64">
        {showTicker && <ScoreTicker user={user} expire={expire} tableId={tableId} />}
        {!isTable && (
          <header className="glass-bar flex h-14 items-center justify-between gap-2 border-b px-3 nav:hidden">
            <Logo badge={devAvailable && <DevLinks active={devActive} compact />} />
            <div className="flex shrink-0 items-center gap-1">
              <PointsPill user={user} />
              <SignOutButton onSignOut={onSignOut} busy={signingOut} />
            </div>
          </header>
        )}
      </div>

      <main className={cn("vt-page nav:pl-64", !isTable && "pb-20 nav:pb-0")}>{children}</main>

      <nav
        aria-label="Main (phone)"
        className="vt-tabs glass-bar fixed inset-x-0 bottom-0 z-30 grid h-16 grid-cols-5 border-t nav:hidden"
      >
        {NAV.map(({ to, short, icon: Icon }) => {
          const active = isActive(pathname, to);
          const isHome = to === "/";
          if (off(to))
            return (
              <span
                key={to}
                aria-disabled="true"
                title={NO_TICKETS}
                className="flex flex-col items-center justify-center gap-1 text-[10px] font-semibold uppercase tracking-wider text-muted-foreground opacity-40"
              >
                <Icon className="size-5" />
                {short}
              </span>
            );
          return (
            <Link
              key={to}
              to={to}
              className={cn(
                "relative flex flex-col items-center justify-center gap-1 text-[10px] font-semibold uppercase tracking-wider",
                active ? "text-primary" : isHome ? "text-foreground" : "text-muted-foreground",
              )}
            >
              <Icon
                className={cn(
                  isHome ? "w-10 h-7" : "size-5",
                  active ? "text-primary" : isHome ? "text-foreground" : "",
                )}
              />
              {short}
            </Link>
          );
        })}
      </nav>
    </div>
  );
}

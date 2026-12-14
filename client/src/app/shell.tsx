import { useLayoutEffect, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { BookOpen, LogOut, SlidersHorizontal, Ticket, Users } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Logo } from "@/components/logo";
import { cn } from "@/lib/utils";
import { SidebarTables } from "@/features/tables";
import { useHasTickets } from "@/features/bets";
import { useUser } from "@/features/people";
import { ScoreTicker } from "@/features/sports";
import { useRealtimeFeed, useRealtimeStatus } from "@/lib/realtime";
import { settlementsFeed } from "@/lib/realtime-connection";
import { keys } from "@/lib/query-keys";
import { useDevAvailable } from "@/features/devdata";
import { BrandMark } from "@/components/brand-mark";
import { DevLinks } from "./dev-links";
import { pageRendered } from "./page-transitions";

const NAV = [
  { to: "/tickets", label: "Tickets", short: "Tickets", icon: Ticket },
  { to: "/friends", label: "Friends", short: "Friends", icon: Users },
  { to: "/", label: "Home", short: "", icon: BrandMark },
  { to: "/how-to-play", label: "Guide", short: "Guide", icon: BookOpen },
  { to: "/preferences", label: "Preferences", short: "Prefs", icon: SlidersHorizontal },
];

const NO_TICKETS = "Tickets show up once a bet starts at one of your tables.";

const isActive = (pathname: string, to: string) =>
  to === "/" ? pathname === "/" : pathname.startsWith(to);

/** Refreshes your settle-ups wherever they show (Friends, profile popups) when the settlements feed says so. */
function SettlementUpdates() {
  const user = useUser();
  const queryClient = useQueryClient();
  useRealtimeFeed(settlementsFeed, () => {
    void queryClient.invalidateQueries({ queryKey: keys.settlements(user.id) });
  });
  return null;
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
- The signed-in frame: a sidebar on desktop (navigation, your tables and requests), a top bar and bottom tab bar on
- phones, and the score ticker everywhere except a table page and the game page (which lists the same games).
 */
export function AppShell({
  pathname,
  onSignOut,
  signingOut,
  children,
}: {
  pathname: string;
  onSignOut: () => void;
  signingOut: boolean;
  children: ReactNode;
}) {
  const user = useUser();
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
      <SettlementUpdates />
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
        <SidebarTables pathname={pathname} />
        <div className="mt-auto flex shrink-0 items-center justify-between gap-2 border-t p-4">
          <p className="truncate text-xs text-muted-foreground">Signed in as {user.username}</p>
          <LiveStatus />
        </div>
      </aside>

      <div className="vt-top sticky top-0 z-30 nav:ml-64">
        {showTicker && <ScoreTicker tableId={tableId} />}
        {!isTable && (
          <header className="glass-bar flex h-14 items-center justify-between gap-2 border-b px-3 nav:hidden">
            <Logo badge={devAvailable && <DevLinks active={devActive} compact />} />
            <SignOutButton onSignOut={onSignOut} busy={signingOut} />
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

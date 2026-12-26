import { lazy, Suspense, useEffect, useState, type ComponentType, type ReactNode } from "react";
import { startPerfReporting } from "@/lib/perf";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useRouterState } from "@tanstack/react-router";
import { Button } from "@/components/ui/button";
import {
  SIGNED_OUT,
  backendErrorMessage,
  forgetReads,
  isTransient,
  isUnauthorized,
} from "@/lib/api-client";
import { expireSession, onSessionExpired } from "@/lib/session-expiry";
import { currentUser, signInAs, signOut, SignIn } from "@/features/auth";
import { GamePage, HomePage, TablePage } from "@/features/tables";
import { SignedInUser, type User } from "@/features/people";
import { OpenedLink, linkTokenIn, useOpenedLink } from "@/features/social";
import { AppShell } from "./shell";
import { resetDemo, useDevAvailable } from "@/features/devdata";
import { DevLinks } from "./dev-links";
import { Logo } from "@/components/logo";
import { staleAfterBetChange, TicketsPage } from "@/features/bets";
import { RealtimeProvider, useRealtimeFeed } from "@/lib/realtime";
import { personalFeed } from "@/lib/realtime-connection";
import { useInvalidateSoon } from "@/lib/invalidate-soon";
import { chatPreviewsKey } from "@/features/chat";
import { sessionKey, tablesKey, keys, userKey } from "@/lib/query-keys";
import { cn } from "@/lib/utils";
import { LoadingScreen, Spinner } from "@/components/loading";
import { toast } from "sonner";

/*
 * Pages most players rarely open, and the admin and dev tools a player never does, load on first use, so the first
 * load is only the session, Home, tables and tickets.
 */
const AdminWorkspace = lazy(() =>
  import("@/features/admin").then((m) => ({ default: m.AdminWorkspace })),
);
const GoogleWelcome = lazy(() =>
  import("@/features/auth").then((m) => ({ default: m.GoogleWelcome })),
);
const TermsPage = lazy(() => import("@/features/legal").then((m) => ({ default: m.TermsPage })));
const PrivacyPage = lazy(() =>
  import("@/features/legal").then((m) => ({ default: m.PrivacyPage })),
);
const DevPage = lazy(() => import("@/features/devdata").then((m) => ({ default: m.DevPage })));
/**
 * A page loaded on first use that can also be fetched ahead (`preload`). Once fetched it renders at once, as a
 * normal component: a `lazy` page suspends on its first render even when its code is already here, which would
 * hold the page change back (and its transition would capture the old page as the new one).
 */
function preloadable<P extends object>(load: () => Promise<ComponentType<P>>) {
  let ready: ComponentType<P> | null = null;
  let pending: Promise<ComponentType<P>> | null = null;
  const preload = () =>
    (pending ??= load().then((component) => {
      ready = component;
      return component;
    }));
  const Lazy = lazy(() => preload().then((component) => ({ default: component })));
  function Preloadable(props: P) {
    const Ready = ready;
    return Ready ? <Ready {...props} /> : <Lazy {...props} />;
  }
  return Object.assign(Preloadable, { preload });
}

const GuidePage = preloadable(() => import("@/features/guide").then((m) => m.GuidePage));
const FriendsPage = preloadable(() => import("@/features/social").then((m) => m.FriendsPage));
const PreferencesPage = preloadable(() =>
  import("@/features/preferences").then((m) => m.PreferencesPage),
);

/**
 * Fetches the tab pages' code once the app is idle, so opening one shows it at once (no spinner) and its page
 * transition shows the new page rather than the old one while the code arrives.
 */
function usePreloadTabPages() {
  useEffect(() => {
    const load = () => {
      void GuidePage.preload();
      void FriendsPage.preload();
      void PreferencesPage.preload();
    };
    if ("requestIdleCallback" in window) {
      const id = window.requestIdleCallback(load, { timeout: 4000 });
      return () => window.cancelIdleCallback(id);
    }
    const id = setTimeout(load, 1500);
    return () => clearTimeout(id);
  }, []);
}
const ArchivedTable = lazy(() =>
  import("@/features/tables").then((m) => ({ default: m.ArchivedTable })),
);

/** A page loading on first use: the whole screen outside the app's frame, or a spinner inside it. */
function Page({ children, inline = false }: { children: ReactNode; inline?: boolean }) {
  return (
    <Suspense
      fallback={
        inline ? (
          <div role="status" aria-label="Loading" className="flex justify-center py-16">
            <Spinner className="size-6 text-muted-foreground" />
          </div>
        ) : (
          <LoadingScreen label="Loading" />
        )
      }
    >
      {children}
    </Suspense>
  );
}

export function App() {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [notice, setNotice] = useState<string | null>(null);
  const [resetting, setResetting] = useState(false);
  const session = useQuery({
    queryKey: sessionKey,
    queryFn: ({ signal }) => currentUser(signal),
  });
  const pathname = useRouterState({ select: (state) => state.location.pathname });
  // A friend or table link: kept in this browser, then answered over Home once someone is signed in.
  const [openedLink, setOpenedLink] = useOpenedLink();
  const arriving = linkTokenIn(pathname);
  useEffect(() => {
    if (!arriving) return;
    setOpenedLink(arriving);
    void navigate({ to: "/", replace: true });
  }, [arriving, setOpenedLink, navigate]);
  // Signed out, the dev icons and the Dev page still work on a dev backend.
  const devAvailable = useDevAvailable("guest");

  async function clearSession(message?: string) {
    await queryClient.cancelQueries({ queryKey: sessionKey });
    queryClient.setQueryData(sessionKey, null);
    setNotice(message ?? null);
  }

  // Any read or write the server answers with 401 ends the session here, with the server's words
  // (lib/session-expiry.ts), so no view handles that itself.
  useEffect(
    () =>
      onSessionExpired((message) => {
        if (!queryClient.getQueryData(sessionKey)) return;
        void queryClient.cancelQueries({ queryKey: sessionKey });
        queryClient.setQueryData(sessionKey, null);
        setNotice(message);
      }),
    [queryClient],
  );

  // Drop the previous user's data only after the signed-in views have unmounted; removing it
  // while they are still mounted lets a re-render fetch it again.
  const signedOut = session.data === null;
  useEffect(() => {
    if (!signedOut) return;
    void queryClient.cancelQueries({ queryKey: tablesKey });
    queryClient.removeQueries({ queryKey: tablesKey });
    forgetReads();
  }, [signedOut, queryClient]);

  // Browser timings for the admin Perf tab, sent only while someone is signed in.
  const signedInId = session.data?.id ?? null;
  useEffect(() => (signedInId ? startPerfReporting() : undefined), [signedInId]);

  async function loginAs(userId?: string) {
    await startSession(await signInAs(userId));
  }

  // Every sign-in starts on Home: the URL may still be the previous session's page (possibly another
  // account's table), and the app routes by URL.
  async function startSession(user: Awaited<ReturnType<typeof signInAs>>) {
    await navigate({ to: "/", replace: true });
    await queryClient.cancelQueries({ queryKey: sessionKey });
    await queryClient.cancelQueries({ queryKey: tablesKey });
    queryClient.removeQueries({ queryKey: tablesKey });
    forgetReads();
    queryClient.setQueryData(sessionKey, user);
    setNotice(null);
  }

  async function logout() {
    try {
      await signOut();
    } catch (error) {
      if (!isUnauthorized(error)) throw error;
    }
    setOpenedLink(null);
    await clearSession();
  }

  /**
   * The demo reset ends every session a second in, then seeds for several more. The signed-in views step aside
   * for the whole reset, so nothing reads as "session expired" halfway through.
   */
  async function resetWorld() {
    setResetting(true);
    try {
      await resetDemo();
      await navigate({ to: "/", replace: true });
      await clearSession("The demo world was reset. Sign in again.");
    } catch (error) {
      toast.error(`The reset didn't finish: ${backendErrorMessage(error)}`);
      await queryClient.invalidateQueries({ queryKey: sessionKey });
    } finally {
      setResetting(false);
    }
  }

  // The Terms and Privacy Policy are public: they read the same signed in or out, without waiting for the session.
  if (pathname === "/terms")
    return (
      <Page>
        <TermsPage />
      </Page>
    );
  if (pathname === "/privacy")
    return (
      <Page>
        <PrivacyPage />
      </Page>
    );
  if (resetting)
    return <LoadingScreen label="Resetting the demo world" message="Resetting the demo world" />;
  if (arriving) return <LoadingScreen label="Opening your link" />;
  if (session.isPending) return <LoadingScreen label="Checking your session" />;
  if (session.isError) {
    return (
      <main className="mx-auto max-w-lg space-y-4 p-6">
        <h1 className="text-xl font-semibold">Can't check your session</h1>
        <p role="alert">{backendErrorMessage(session.error)}</p>
        <Button onClick={() => void session.refetch()}>Try again</Button>
      </main>
    );
  }
  if (!session.data) {
    if (pathname === "/dev" && devAvailable)
      return <SignedOutDev onReset={() => void resetWorld()} />;
    // Where Google sends a browser back when it isn't simply signed in: a new account's sign-up, or why it failed.
    if (pathname === "/welcome")
      return (
        <Page>
          <GoogleWelcome linkToken={openedLink} onDone={startSession} />
        </Page>
      );
    return (
      <SignIn
        loginAs={loginAs}
        notice={notice ?? (openedLink ? "Sign in to open your link." : null)}
        extras={devAvailable ? <DevLinks active={false} /> : undefined}
      />
    );
  }
  if (session.data.role === "ADMIN")
    return (
      <Page>
        <SignedInUser user={session.data}>
          <AdminWorkspace key={session.data.id} logout={logout} />
        </SignedInUser>
      </Page>
    );
  return (
    <TableWorkspace
      key={session.data.id}
      user={session.data}
      logout={logout}
      endSession={(message) => void clearSession(message)}
      resetWorld={() => void resetWorld()}
      openedLink={openedLink}
      onLinkDone={() => setOpenedLink(null)}
    />
  );
}

/** The Dev page without signing in (dev backend only): the demo reset and the dev sports controls. */
function SignedOutDev({ onReset }: { onReset: () => void }) {
  return (
    <main className="min-h-dvh bg-background px-4 py-6 md:px-8">
      <div className="mx-auto max-w-4xl space-y-6">
        <div className="flex items-center justify-between">
          <Logo badge={<DevLinks active />} />
          <Button asChild variant="outline" size="sm">
            <Link to="/">Sign in</Link>
          </Button>
        </div>
        <Page>
          <DevPage scope="guest" onReset={onReset} />
        </Page>
      </div>
    </main>
  );
}

function TableWorkspace({
  user,
  logout,
  endSession,
  resetWorld,
  openedLink,
  onLinkDone,
}: {
  user: User;
  logout: () => Promise<void>;
  /** Signs out with a notice (account deleted). */
  endSession: (message: string) => void;
  /** Resets the demo world (Dev page); ends the session when done. */
  resetWorld: () => void;
  /** A friend or table link opened in this browser and not answered yet. */
  openedLink: string | null;
  onLinkDone: () => void;
}) {
  const queryClient = useQueryClient();
  usePreloadTabPages();
  // The page shown follows the resolved location, which the router changes inside a page transition's update step,
  // so the transition captures the old page before it goes (app/page-transitions.ts).
  const pathname = useRouterState({
    select: (state) => (state.resolvedLocation ?? state.location).pathname,
  });
  const match = /^\/tables\/([^/]+)\/?$/.exec(pathname);
  const archiveId = /^\/archives\/([^/]+)\/?$/.exec(pathname)?.[1];
  const tableId = match?.[1];
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function handleLogout() {
    setBusy(true);
    setError(null);
    try {
      await logout();
    } catch (failure) {
      setError(backendErrorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  return (
    <SignedInUser user={user}>
      <RealtimeProvider
        // Updates may have been missed while disconnected, so refetch everything on (re)connect.
        onConnected={() =>
          void queryClient.invalidateQueries({ queryKey: [...tablesKey, user.id] })
        }
        // A closed socket can mean the session ended; HTTP is authoritative, so ask it. A dropped
        // connection or a server failure is left to the reconnecting socket; anything else is a bug and
        // reaches error capture.
        onClosed={() =>
          void currentUser().then(
            (current) => {
              if (current?.id !== user.id) expireSession(SIGNED_OUT);
            },
            (error: unknown) => {
              if (!isTransient(error)) throw error;
            },
          )
        }
      >
        <PersonalUpdates user={user} />
        {openedLink && <OpenedLink key={openedLink} token={openedLink} onDone={onLinkDone} />}
        <AppShell pathname={pathname} onSignOut={() => void handleLogout()} signingOut={busy}>
          {error && (
            <p role="alert" className="mx-auto max-w-4xl px-4 pt-4 text-loss md:px-8">
              {error}
            </p>
          )}
          {tableId ? (
            // The table page fills the screen, like the felt in a card room.
            <TablePage key={tableId} tableId={tableId} />
          ) : (
            // Home (its Tickets column), the guide (its card rows) and the game page (two lists) are wider on desktop.
            <div
              className={cn(
                "mx-auto space-y-6 px-4 py-8 md:px-8",
                pathname === "/" || pathname === "/how-to-play" || pathname === "/games"
                  ? "max-w-6xl"
                  : "max-w-4xl",
              )}
            >
              <Page inline>
                {pathname === "/" ? (
                  <HomePage />
                ) : pathname === "/games" ? (
                  <GamePage />
                ) : pathname === "/friends" ? (
                  <FriendsPage />
                ) : pathname === "/how-to-play" ? (
                  <GuidePage />
                ) : pathname === "/preferences" ? (
                  <PreferencesPage
                    onAccountDeleted={() => endSession("Your account was deleted.")}
                  />
                ) : archiveId ? (
                  <ArchivedTable key={archiveId} tableId={archiveId} />
                ) : pathname === "/dev" ? (
                  <DevPage scope={user.id} onReset={resetWorld} />
                ) : pathname === "/tickets" ? (
                  <TicketsPage />
                ) : (
                  <div className="space-y-3">
                    <h1 className="text-xl font-semibold">This page is not connected yet</h1>
                    <Link to="/" className="text-primary underline">
                      Your tables
                    </Link>
                  </div>
                )}
              </Page>
            </div>
          )}
        </AppShell>
      </RealtimeProvider>
    </SignedInUser>
  );
}

/** How long data the personal feed keeps fresh counts as fresh without a refetch: a backstop for a missed event. */
const FED_STALE_MS = 60_000;

/**
 * Refreshes the table list, displayed profiles, your tickets and the chat previews when the personal
 * feed says they changed. The server also routes every one of your tables' bet and chat changes here, so Home
 * listens on one feed instead of two per table; those refetch at most once every 5 s (useInvalidateSoon).
 */
function PersonalUpdates({ user }: { user: User }) {
  const queryClient = useQueryClient();
  const invalidateSoon = useInvalidateSoon();
  // What this feed refreshes needn't refetch on every page visit; a reconnect refreshes all of it (onConnected).
  // Everything else keeps refetching when a page opens: table pages hear their feeds only while open.
  useState(() => {
    for (const key of [
      keys.tables(user.id),
      keys.myBets(user.id),
      userKey(user.id, "invites"),
      chatPreviewsKey(user.id),
    ]) {
      queryClient.setQueryDefaults(key, { staleTime: FED_STALE_MS });
    }
    return null;
  });
  useRealtimeFeed(personalFeed, (event) => {
    if (event.type === "bet.changed" || event.type === "bets.changed") {
      // Home's tickets, in-play tables and the Tickets page all live under "my-bets".
      invalidateSoon(keys.myBets(user.id), staleAfterBetChange);
    } else if (event.type === "chat.changed") {
      invalidateSoon(chatPreviewsKey(user.id));
    } else if (event.type === "invitations.changed") {
      void queryClient.invalidateQueries({ queryKey: [...tablesKey, user.id, "invites"] });
    } else if (event.type === "tables.changed") {
      void queryClient.invalidateQueries({ queryKey: [...tablesKey, user.id, "list"] });
      // Joining, leaving or a deleted table changes whose tickets you see.
      void queryClient.invalidateQueries({ queryKey: keys.myBets(user.id) });
    } else if (event.type === "profile.changed" && event.resourceId) {
      const id = event.resourceId;
      void queryClient.invalidateQueries({
        predicate: ({ queryKey }) =>
          queryKey[0] === tablesKey[0] && queryKey.at(-2) === "profile" && queryKey.at(-1) === id,
      });
    }
  });
  return null;
}

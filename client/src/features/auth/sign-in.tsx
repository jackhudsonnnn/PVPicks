import { useState } from "react";
import { LogIn } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Logo } from "@/components/logo";
import { backendErrorMessage } from "@/lib/api-client";
import { useDemo } from "@/features/devdata";
import { GoogleButton } from "./google-button";
import { LoadingScreen, Spinner } from "@/components/loading";
import { useAppMode, useGoogleSignIn } from "@/lib/app-mode";
import { continueWithGoogle } from "./api";
import { LegalLinks } from "./welcome";

/**
 * Sign-in, by the backend's mode: with Google sign-in on (production, or a dev backend given a Google client), one
 * Continue with Google button that leaves for Google and comes back signed in or at `/welcome`. Otherwise, in dev with
 * the demo on, production's look (one Continue with Google button),
 * whose stand-in signs in the demo admin; the admin portal's players each have Sign in as. Otherwise (the LAN party, or a dev backend without the demo) players type their
 * username and the code the admin gave them, or scan their QR code, which opens `/signin#<id>.<code>` instead (the
 * id, not the name, so a rename doesn't break it). The admin signs in at `/admin` ({@link AdminSignIn}), which
 * nothing here links to. Without Google, accounts are provisioned, so there is no sign-up.
 */
export function SignIn({
  loginAs,
  loginWithCode,
  notice,
  extras,
}: {
  /** Without a user id, the demo admin. */
  loginAs: (userId?: string) => Promise<void>;
  loginWithCode: (username: string, code: string) => Promise<void>;
  notice: string | null;
  /** Shown beside the logo, e.g. the dev backend's Dev and docs icons. */
  extras?: React.ReactNode;
}) {
  const mode = useAppMode();
  const google = useGoogleSignIn();
  // Only dev has the demo. A dev backend without it (tests) answers 404, which resolves to null: codes then.
  const demo = useDemo("guest");
  const [playerName, setPlayerName] = useState("");
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submitCode(event: React.FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await loginWithCode(playerName, code);
      setCode("");
    } catch (failure) {
      setError(backendErrorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  /** Dev without a Google client: the stand-in signs in the demo admin. */
  async function standInSignIn() {
    setBusy(true);
    setError(null);
    try {
      await loginAs();
    } catch (failure) {
      setError(backendErrorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  // Until the mode (and in dev, the demo) answers, the same splash as the session check, so the two read as one
  // step. A failed demo check falls back to the code form.
  if (mode === undefined || (mode === "dev" && !google && demo.isPending))
    return <LoadingScreen label="Checking sign-in options" />;

  if (google)
    return (
      <main className="flex min-h-dvh items-center justify-center bg-background px-4 py-10">
        <div className="w-full max-w-sm space-y-6">
          <Logo asLink={false} className="justify-center" badge={extras} />
          {notice && (
            <p role="status" className="text-sm">
              {notice}
            </p>
          )}
          <div className="space-y-4 rounded-2xl border bg-surface p-5">
            <h1 className="font-display text-2xl font-extrabold uppercase">Sign in</h1>
            <GoogleButton
              busy={busy}
              onClick={() => {
                setBusy(true);
                continueWithGoogle();
              }}
            />
          </div>
          <LegalLinks />
        </div>
      </main>
    );

  return (
    <main className="flex min-h-dvh items-center justify-center bg-background px-4 py-10">
      <div className="w-full max-w-sm space-y-6">
        <Logo asLink={false} className="justify-center" badge={extras} />
        {notice && (
          <p role="status" className="text-sm">
            {notice}
          </p>
        )}
        {mode === "dev" && demo.data ? (
          <div className="space-y-4 rounded-2xl border bg-surface p-5">
            <h1 className="font-display text-2xl font-extrabold uppercase">Sign in</h1>
            <GoogleButton busy={busy} onClick={() => void standInSignIn()} />
            {error && (
              <p role="alert" className="text-sm text-loss">
                {error}
              </p>
            )}
          </div>
        ) : (
          <>
            <form onSubmit={submitCode} className="space-y-4 rounded-2xl border bg-surface p-5">
              <h1 className="font-display text-2xl font-extrabold uppercase">Sign in</h1>
              <p className="text-sm text-muted-foreground">
                Scan the QR code the admin shows you, or type your username and code here.
              </p>
              <div className="space-y-1.5">
                <Label htmlFor="player-username">Username</Label>
                <Input
                  id="player-username"
                  autoComplete="username"
                  autoCapitalize="none"
                  autoCorrect="off"
                  spellCheck={false}
                  maxLength={15}
                  value={playerName}
                  onChange={(event) => setPlayerName(event.target.value)}
                  required
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="code">Your code</Label>
                <Input
                  id="code"
                  autoComplete="one-time-code"
                  autoCapitalize="characters"
                  autoCorrect="off"
                  spellCheck={false}
                  maxLength={9}
                  placeholder="K7QM"
                  className="h-14 text-center font-mono text-3xl uppercase tracking-[0.4em]"
                  value={code}
                  onChange={(event) => setCode(event.target.value.toUpperCase())}
                  required
                />
              </div>
              {error && (
                <p role="alert" className="text-sm text-loss">
                  {error}
                </p>
              )}
              <Button
                type="submit"
                variant="hero"
                size="lg"
                className="w-full"
                disabled={busy || !playerName.trim() || code.replace(/[\s-]/g, "").length !== 4}
              >
                {busy ? <Spinner /> : <LogIn />} Sign in
              </Button>
            </form>
          </>
        )}
      </div>
    </main>
  );
}

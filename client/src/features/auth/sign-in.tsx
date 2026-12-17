import { useState } from "react";
import { Logo } from "@/components/logo";
import { backendErrorMessage } from "@/lib/api-client";
import { useDemo } from "@/features/devdata";
import { GoogleButton } from "./google-button";
import { LoadingScreen } from "@/components/loading";
import { useAppMode, useGoogleSignIn } from "@/lib/app-mode";
import { continueWithGoogle } from "./api";
import { LegalLinks } from "./welcome";

/**
 * Sign-in: one Continue with Google button. With Google sign-in on (production, or a dev backend given a Google
 * client) it leaves for Google and comes back signed in or at `/welcome`. In dev with the demo on, its stand-in signs
 * in the demo admin, whose admin portal has Sign in as for every player. A backend with neither (tests) says so.
 */
export function SignIn({
  loginAs,
  notice,
  extras,
}: {
  /** Without a user id, the demo admin. */
  loginAs: (userId?: string) => Promise<void>;
  notice: string | null;
  /** Shown beside the logo, e.g. the dev backend's Dev and docs icons. */
  extras?: React.ReactNode;
}) {
  const mode = useAppMode();
  const google = useGoogleSignIn();
  // Only dev has the demo. A dev backend without it answers 404, which resolves to null.
  const demo = useDemo("guest");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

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

  // Until the mode (and in dev, the demo) answers, the same splash as the session check, so the two read as one step.
  if (mode === undefined || (mode === "dev" && !google && demo.isPending))
    return <LoadingScreen label="Checking sign-in options" />;

  const available = google || Boolean(demo.data);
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
          {available ? (
            <GoogleButton
              busy={busy}
              onClick={() => {
                if (!google) return void standInSignIn();
                setBusy(true);
                continueWithGoogle();
              }}
            />
          ) : (
            <p className="text-sm text-muted-foreground">
              Sign-in isn&apos;t set up on this server.
            </p>
          )}
          {error && (
            <p role="alert" className="text-sm text-loss">
              {error}
            </p>
          )}
        </div>
        <LegalLinks />
      </div>
    </main>
  );
}

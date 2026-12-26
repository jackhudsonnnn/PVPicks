import { useEffect, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { UserPlus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Logo } from "@/components/logo";
import { LoadingScreen, Spinner } from "@/components/loading";
import { backendErrorMessage } from "@/lib/api-client";
import { useFormRules } from "@/lib/app-mode";
import { textProblem } from "@/lib/form-rules";
import { continueWithGoogle, pendingGoogleSignIn, signInWithGoogle, signUpWithGoogle } from "./api";
import { GoogleButton } from "./google-button";

type User = Awaited<ReturnType<typeof signInWithGoogle>>;

/**
 * `/welcome`, where Google sends every browser back: a returning account is signed in straight away (from here, so the
 * request carries the browser's earlier session cookie and the server ends it), a new person picks a username and
 * confirms they're 18 or older and agree to the Terms and Privacy Policy (which, for anyone but an admin, sends the
 * admin a request to join: the page then says so in the server's words), or the page says why sign-in failed. Continue
 * with Google is there to try again.
 */
export function GoogleWelcome({
  linkToken,
  onDone,
}: {
  /** The friend or table link they opened first, sent with a new person's request. */
  linkToken: string | null;
  onDone: (user: User) => Promise<void>;
}) {
  // Read once: a failure is shown once, so a refetch would only find nothing waiting.
  const pending = useQuery({
    queryKey: ["auth", "google-pending"],
    queryFn: ({ signal }) => pendingGoogleSignIn(signal),
    retry: false,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
  });

  if (pending.isPending) return <LoadingScreen label="Checking your Google sign-in" />;
  if (pending.data?.kind === "signIn") return <FinishSignIn onDone={onDone} />;

  return (
    <main className="flex min-h-dvh items-center justify-center bg-background px-4 py-10">
      <div className="w-full max-w-sm space-y-6">
        <Logo asLink={false} className="justify-center" />
        {pending.data?.kind === "signUp" ? (
          <SignUpForm
            email={pending.data.email}
            suggested={pending.data.suggestedUsername}
            admin={pending.data.admin}
            linkToken={linkToken}
            onDone={onDone}
          />
        ) : (
          <div className="space-y-4 rounded-2xl border bg-surface p-5">
            <h1 className="font-display text-2xl font-extrabold uppercase">Sign in</h1>
            <p role="alert" className="text-sm">
              {pending.data?.kind === "failed"
                ? pending.data.message
                : backendErrorMessage(pending.error)}
            </p>
            <GoogleButton busy={false} onClick={continueWithGoogle} />
          </div>
        )}
        <LegalLinks />
      </div>
    </main>
  );
}

/** Signs a returning account in once, then hands over to the app; on a refusal, says why. */
function FinishSignIn({ onDone }: { onDone: (user: User) => Promise<void> }) {
  const [error, setError] = useState<string | null>(null);
  const started = useRef(false);
  useEffect(() => {
    if (started.current) return;
    started.current = true;
    signInWithGoogle()
      .then(onDone)
      .catch((failure: unknown) => setError(backendErrorMessage(failure)));
  }, [onDone]);

  if (!error) return <LoadingScreen label="Signing you in" />;
  return (
    <main className="flex min-h-dvh items-center justify-center bg-background px-4 py-10">
      <div className="w-full max-w-sm space-y-6">
        <Logo asLink={false} className="justify-center" />
        <div className="space-y-4 rounded-2xl border bg-surface p-5">
          <h1 className="font-display text-2xl font-extrabold uppercase">Sign in</h1>
          <p role="alert" className="text-sm">
            {error}
          </p>
          <GoogleButton busy={false} onClick={continueWithGoogle} />
        </div>
        <LegalLinks />
      </div>
    </main>
  );
}

function SignUpForm({
  email,
  suggested,
  admin,
  linkToken,
  onDone,
}: {
  email: string | undefined;
  suggested: string;
  admin: boolean;
  linkToken: string | null;
  onDone: (user: User) => Promise<void>;
}) {
  const rules = useFormRules();
  const [username, setUsername] = useState(suggested);
  const [agreed, setAgreed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [requested, setRequested] = useState<string | null>(null);

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    const normalized = username.trim().toLowerCase();
    const invalid = textProblem(rules?.username, normalized);
    setError(invalid);
    if (invalid) return;
    setBusy(true);
    try {
      const outcome = await signUpWithGoogle(normalized, agreed, linkToken);
      if (outcome.kind === "requested") setRequested(outcome.message);
      else await onDone(outcome.user);
    } catch (failure) {
      setError(backendErrorMessage(failure));
      setBusy(false);
    }
  }

  if (requested)
    return (
      <div className="space-y-4 rounded-2xl border bg-surface p-5">
        <h1 className="font-display text-2xl font-extrabold uppercase">Request sent</h1>
        <p role="status" className="text-sm">
          {requested}
        </p>
        <GoogleButton busy={false} onClick={continueWithGoogle} />
      </div>
    );

  return (
    <form
      onSubmit={(event) => void submit(event)}
      className="space-y-4 rounded-2xl border bg-surface p-5"
    >
      <h1 className="font-display text-2xl font-extrabold uppercase">Welcome</h1>
      <p className="text-sm text-muted-foreground">
        {email ? `Signed in with Google as ${email}. ` : ""}
        {admin
          ? "This is an admin account. Pick the username your friends will see."
          : "Pick the username your friends will see. The admin has to let you in before you can play."}
      </p>
      <div className="space-y-1.5">
        <Label htmlFor="new-username">Username</Label>
        <Input
          id="new-username"
          autoComplete="username"
          autoCapitalize="none"
          autoCorrect="off"
          spellCheck={false}
          maxLength={rules?.username.max}
          value={username}
          onChange={(event) => setUsername(event.target.value)}
          required
        />
        {rules?.username.hint && (
          <p className="text-xs text-muted-foreground">{rules.username.hint}</p>
        )}
      </div>
      <label className="flex items-start gap-3 text-sm">
        <input
          type="checkbox"
          className="mt-0.5 size-4 shrink-0 accent-primary"
          checked={agreed}
          onChange={(event) => setAgreed(event.target.checked)}
        />
        <span>
          I'm 18 or older and agree to the{" "}
          <a href="/terms" target="_blank" rel="noreferrer" className="underline">
            Terms
          </a>{" "}
          and{" "}
          <a href="/privacy" target="_blank" rel="noreferrer" className="underline">
            Privacy Policy
          </a>
          .
        </span>
      </label>
      {error && (
        <p role="alert" className="text-sm text-loss">
          {error}
        </p>
      )}
      <Button type="submit" variant="hero" size="lg" className="w-full" disabled={busy}>
        {busy ? <Spinner /> : <UserPlus />} {admin ? "Create account" : "Ask to join"}
      </Button>
    </form>
  );
}

/** The Terms and Privacy Policy, under every sign-in form. */
export function LegalLinks() {
  return (
    <p className="text-center text-xs text-muted-foreground">
      <a href="/terms" className="underline">
        Terms
      </a>
      {" · "}
      <a href="/privacy" className="underline">
        Privacy Policy
      </a>
    </p>
  );
}

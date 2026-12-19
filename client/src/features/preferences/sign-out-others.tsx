import { useState } from "react";
import { Button } from "@/components/ui/button";
import { SettingsSection } from "@/components/settings";
import { backendErrorMessage } from "@/lib/api-client";
import { signOutOtherDevices } from "./api";

/** "Sign out of other devices", on the Account tab: ends every session but this one. */
export function SignOutOthersSection() {
  const [busy, setBusy] = useState(false);
  const [ended, setEnded] = useState<number | null>(null);
  const [problem, setProblem] = useState<string | null>(null);

  async function signOutOthers() {
    setBusy(true);
    setProblem(null);
    setEnded(null);
    try {
      setEnded(await signOutOtherDevices());
    } catch (error) {
      setProblem(backendErrorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <SettingsSection
      title="Other devices"
      description="Signed in on a phone or computer you no longer use? Sign out everywhere except here."
    >
      <div className="space-y-2 px-4 py-3.5 sm:px-5">
        <Button variant="outline" disabled={busy} onClick={() => void signOutOthers()}>
          {busy ? "Signing out…" : "Sign out of other devices"}
        </Button>
        {ended !== null && (
          <p role="status" className="text-sm text-muted-foreground">
            {ended === 0
              ? "You weren't signed in anywhere else."
              : `Signed out of ${ended} other ${ended === 1 ? "session" : "sessions"}.`}
          </p>
        )}
        {problem && (
          <p role="alert" className="text-sm text-loss">
            {problem}
          </p>
        )}
      </div>
    </SettingsSection>
  );
}

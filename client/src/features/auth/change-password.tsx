import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { SettingsSection } from "@/components/settings";
import { backendErrorMessage } from "@/lib/api-client";
import { changePassword } from "./api";
import { useFormRules } from "@/lib/app-mode";
import { textProblem } from "@/lib/form-rules";

/**
 * Changing your own password with the current one. Other devices are signed out; this one stays. The length hint is
 * the server's; the rest of its password rules (not your username, not a common password) answer on submit.
 */
export function ChangePasswordSection() {
  const rules = useFormRules();
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ ok: boolean; text: string } | null>(null);
  const problem = next ? textProblem(rules?.password, next, { trim: false }) : null;
  const mismatch = confirm.length > 0 && confirm !== next;
  const ready = current.length > 0 && next.length > 0 && !problem && confirm === next;

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!ready) return;
    setBusy(true);
    setMessage(null);
    try {
      await changePassword(current, next);
      setCurrent("");
      setNext("");
      setConfirm("");
      setMessage({ ok: true, text: "Password changed. Your other devices are signed out." });
    } catch (failure) {
      setMessage({
        ok: false,
        text: backendErrorMessage(failure),
      });
    } finally {
      setBusy(false);
    }
  }

  return (
    <SettingsSection
      title="Password"
      description="At least 12 characters. Changing it signs out your other devices."
    >
      <form
        className="space-y-3 px-4 py-4 sm:px-5"
        onSubmit={(event) => void submit(event)}
        noValidate
      >
        <div className="space-y-1.5">
          <Label htmlFor="current-password">Current password</Label>
          <Input
            id="current-password"
            type="password"
            autoComplete="current-password"
            value={current}
            onChange={(event) => setCurrent(event.target.value)}
          />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="new-password">New password</Label>
          <Input
            id="new-password"
            type="password"
            autoComplete="new-password"
            value={next}
            onChange={(event) => setNext(event.target.value)}
            aria-invalid={problem !== null}
          />
          {problem && <p className="text-xs text-destructive">{problem}</p>}
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="confirm-password">Type it again</Label>
          <Input
            id="confirm-password"
            type="password"
            autoComplete="new-password"
            value={confirm}
            onChange={(event) => setConfirm(event.target.value)}
            aria-invalid={mismatch}
          />
          {mismatch && <p className="text-xs text-destructive">The passwords don't match.</p>}
        </div>
        {message && (
          <p
            role={message.ok ? "status" : "alert"}
            className={message.ok ? "text-sm text-muted-foreground" : "text-sm text-destructive"}
          >
            {message.text}
          </p>
        )}
        <Button type="submit" disabled={!ready || busy}>
          Change password
        </Button>
      </form>
    </SettingsSection>
  );
}

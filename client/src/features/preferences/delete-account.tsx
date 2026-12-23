import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { SettingsSection } from "@/components/settings";
import { backendErrorMessage } from "@/lib/api-client";
import { deleteAccount } from "./api";

/**
 * Deleting your account, on the Account tab. Confirmed by typing your username; the server refuses while you're in an
 * Active or Pending bet and says so. On success the session is gone.
 */
export function DeleteAccountSection({
  username,
  onDeleted,
}: {
  username: string;
  onDeleted: () => void;
}) {
  const [open, setOpen] = useState(false);
  const [typed, setTyped] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    setBusy(true);
    setProblem(null);
    try {
      await deleteAccount(typed);
      setOpen(false);
      onDeleted();
    } catch (error) {
      setProblem(backendErrorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <SettingsSection
      title="Delete account"
      description="Removes your profile, friends, chat messages and preferences. Bets and standings stay, shown as “Deleted user”. Tables you host pass to their longest-standing member."
    >
      <div className="px-4 py-3.5 sm:px-5">
        <AlertDialog
          open={open}
          onOpenChange={(next) => {
            setOpen(next);
            setProblem(null);
            setTyped("");
          }}
        >
          <AlertDialogTrigger asChild>
            <Button variant="outline" className="border-loss/60 text-loss hover:bg-loss/10">
              Delete my account
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <form onSubmit={submit} className="space-y-4">
              <AlertDialogHeader>
                <AlertDialogTitle>Delete your account?</AlertDialogTitle>
                <AlertDialogDescription>
                  This can't be undone. Finish your bets first: you can't be in an Active or Pending
                  bet. You leave every table, and your standing at each is recorded.
                </AlertDialogDescription>
              </AlertDialogHeader>
              <div className="space-y-1.5">
                <Label htmlFor="delete-username">
                  Type <span className="font-mono font-bold">{username}</span> to confirm
                </Label>
                <Input
                  id="delete-username"
                  autoComplete="off"
                  autoCapitalize="none"
                  value={typed}
                  onChange={(event) => setTyped(event.target.value)}
                  required
                />
              </div>
              {problem && (
                <p role="alert" className="text-sm text-loss">
                  {problem}
                </p>
              )}
              <AlertDialogFooter>
                <AlertDialogCancel type="button">Cancel</AlertDialogCancel>
                <Button
                  type="submit"
                  variant="destructive"
                  disabled={busy || typed.trim().toLowerCase() !== username.toLowerCase()}
                >
                  {busy ? "Deleting…" : "Delete forever"}
                </Button>
              </AlertDialogFooter>
            </form>
          </AlertDialogContent>
        </AlertDialog>
      </div>
    </SettingsSection>
  );
}

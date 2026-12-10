import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { formatCents } from "@/lib/money";
import type { Bet } from "@/features/bets/api";
import type { BetActions } from "@/features/bets/components/bet-controls";

/** "Pick X?" before a pick goes in, from a ticket or the table's felt. Open while `choice` isn't null. */
export function PickConfirm({
  bet,
  tableId,
  choice,
  actions,
  onClose,
}: {
  bet: Bet;
  tableId: string;
  choice: string | null;
  actions: BetActions | undefined;
  onClose: () => void;
}) {
  return (
    <AlertDialog open={choice !== null} onOpenChange={(o) => !o && onClose()}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>
            {bet.myPick ? `Change your pick from ${bet.myPick} to ${choice}?` : `Pick ${choice}?`}
          </AlertDialogTitle>
          <AlertDialogDescription>
            {bet.forFun
              ? "4fun: no points at stake."
              : `${formatCents(bet.wagerCents)} pts goes in the pot when picks lock.`}{" "}
            You can still change it until the timer runs out.
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>Cancel</AlertDialogCancel>
          <AlertDialogAction
            onClick={() => {
              if (choice !== null) actions?.start({ kind: "pick", tableId, betId: bet.id, choice });
              onClose();
            }}
          >
            Confirm
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

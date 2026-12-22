import { Pencil } from "lucide-react";

/**
 * A suggested ticket's Edit button, beside its send arrow: opens the bet's mode on its setup, filled in from the
 * ticket, to change more than the chips do before the usual Preview and Send. Lighter than the arrow, which sends.
 */
export function EditButton({ disabled, onEdit }: { disabled?: boolean; onEdit: () => void }) {
  return (
    <button
      type="button"
      aria-label="Edit bet"
      title="Edit bet"
      disabled={disabled}
      onClick={onEdit}
      className="flex size-11 shrink-0 items-center justify-center rounded-full border-2 border-ticket-foreground/25 text-ticket-foreground transition-transform active:scale-95 disabled:cursor-default disabled:opacity-60"
    >
      <Pencil aria-hidden className="size-4.5" />
    </button>
  );
}

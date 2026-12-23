import { Send } from "lucide-react";

/**
 * A suggested ticket's arrow, where the status sits on other tickets: opens the bet on Preview, to look over and send
 * there like any other bet. Heavier than the Edit button beside it.
 */
export function PreviewArrow({
  disabled,
  onPreview,
}: {
  disabled?: boolean;
  onPreview: () => void;
}) {
  return (
    <button
      type="button"
      aria-label="Preview bet"
      title="Preview bet"
      disabled={disabled}
      onClick={onPreview}
      className="flex size-11 shrink-0 items-center justify-center rounded-full bg-ticket-foreground text-ticket transition-transform active:scale-95 disabled:cursor-default disabled:opacity-60"
    >
      <Send aria-hidden className="size-5" />
    </button>
  );
}

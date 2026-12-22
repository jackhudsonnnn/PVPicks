import { useState } from "react";
import { Send } from "lucide-react";
import { cn } from "@/lib/utils";

/**
 * A suggested ticket's send arrow, where the status sits on other tickets: one tap sends the bet to the table (with a
 * few seconds to undo). The arrow flies off as it's tapped, or simply fades for people who reduce motion.
 */
export function SendArrow({
  label,
  disabled,
  onSend,
}: {
  /** "Send to Wild Wild Rest". */
  label: string;
  disabled?: boolean;
  onSend: () => void;
}) {
  const [flying, setFlying] = useState(false);
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      disabled={disabled || flying}
      onClick={() => {
        setFlying(true);
        onSend();
      }}
      className="flex size-11 shrink-0 items-center justify-center overflow-hidden rounded-full bg-ticket-foreground text-ticket transition-transform active:scale-95 disabled:cursor-default disabled:opacity-60"
    >
      <Send
        aria-hidden
        className={cn(
          "size-5 transition-all duration-300 ease-in motion-reduce:transition-opacity",
          flying &&
            "translate-x-5 -translate-y-5 opacity-0 motion-reduce:translate-x-0 motion-reduce:translate-y-0",
        )}
      />
    </button>
  );
}

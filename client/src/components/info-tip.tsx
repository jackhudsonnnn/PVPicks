import type { ReactNode } from "react";
import { Info } from "lucide-react";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { cn } from "@/lib/utils";

/**
 * The (i) for what's true but only needed when someone wonders (owner preference: details behind (i), not on the
 * page). Tapping it opens a short note beside it; tapping outside closes it.
 */
export function InfoTip({
  label,
  children,
  className,
}: {
  /** What it's about, for the button's name: "About points limits". */
  label: string;
  children: ReactNode;
  className?: string;
}) {
  return (
    <Popover>
      <PopoverTrigger
        aria-label={label}
        className={cn(
          "inline-flex size-6 shrink-0 items-center justify-center rounded-full text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
          className,
        )}
      >
        <Info className="size-4" />
      </PopoverTrigger>
      <PopoverContent className="w-72 space-y-2 text-sm leading-snug text-muted-foreground">
        {children}
      </PopoverContent>
    </Popover>
  );
}

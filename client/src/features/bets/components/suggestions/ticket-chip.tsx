import type { ReactNode } from "react";
import { ChevronDown } from "lucide-react";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { formatCents } from "@/lib/money";
import { ValueSlider } from "@/features/bets/components/form-parts";
import { windowLabel } from "@/lib/time";

/**
 * One of a suggested ticket's numbers you can change before sending, in the footer where the number sits: tap it to
 * change it right there. The value keeps the footer's look, with a small arrow that says it opens.
 */
export function TicketChip({
  value,
  label,
  children,
}: {
  value: ReactNode;
  /** What it changes, for screen readers: "Change the wager". */
  label: string;
  children: ReactNode;
}) {
  return (
    <Popover>
      <PopoverTrigger asChild>
        <button
          type="button"
          aria-label={label}
          className="inline-flex items-center gap-0.5 rounded-md border border-ticket-foreground/20 px-1.5 hover:border-ticket-foreground/60"
        >
          {value}
          <ChevronDown aria-hidden className="size-3.5 opacity-60" />
        </button>
      </PopoverTrigger>
      <PopoverContent align="end" className="w-72">
        {children}
      </PopoverContent>
    </Popover>
  );
}

/** The wager (or a card game's ante or big blind) in points; 0 is a 4fun bet. The limits are the server's. */
export function WagerChip({
  cents,
  max,
  name,
  onChange,
}: {
  cents: number;
  max: number;
  /** "Wager", "Ante", "Big blind". */
  name: string;
  onChange: (cents: number) => void;
}) {
  return (
    <TicketChip
      value={cents === 0 ? "4fun" : formatCents(cents)}
      label={`Change the ${name.toLowerCase()}`}
    >
      <ValueSlider
        value={cents}
        min={0}
        max={max}
        step={10}
        format={(v) => formatCents(v)}
        sliderLabel={`${name} in points`}
        note={cents === 0 ? "(4fun)" : undefined}
        onChange={onChange}
      />
    </TicketChip>
  );
}

/** How long picks (or a card game's joins) stay open, from the server's choices. */
export function WindowChip({
  sec,
  choices,
  name,
  onChange,
}: {
  sec: number;
  choices: readonly number[];
  /** "Pick window", "Join window". */
  name: string;
  onChange: (sec: number) => void;
}) {
  return (
    <TicketChip value={windowLabel(sec)} label={`Change the ${name.toLowerCase()}`}>
      <SegmentedTabs<string>
        size="sm"
        ariaLabel={name}
        tabs={choices.map((choice) => ({ id: String(choice), label: windowLabel(choice) }))}
        value={String(sec)}
        onChange={(v) => onChange(Number(v))}
      />
    </TicketChip>
  );
}

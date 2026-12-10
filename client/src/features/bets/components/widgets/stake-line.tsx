import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";

/**
 * Your side of a locked bet, in two labelled cells: which side, and what comes back if you win (your points plus your
 * share, from the server, in green with a +), or that it would wash.
 */
export function StakeLine({
  side,
  inCents,
  ifWin,
}: {
  side: string;
  inCents: number;
  ifWin: { upCents: number } | { washes: true };
}) {
  const washes = "washes" in ifWin;
  const cells = [
    { label: "Your side", value: side, win: false },
    {
      label: "If you win",
      value: washes ? "It washes" : `+${formatCents(inCents + ifWin.upCents)}`,
      win: !washes,
    },
  ];
  return (
    <dl className="grid w-full grid-cols-2 gap-2 text-left">
      {cells.map((cell) => (
        <div key={cell.label} className="min-w-0">
          <dt className="truncate font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
            {cell.label}
          </dt>
          <dd className={cn("truncate text-sm font-bold", cell.win && "text-win")}>{cell.value}</dd>
        </div>
      ))}
    </dl>
  );
}

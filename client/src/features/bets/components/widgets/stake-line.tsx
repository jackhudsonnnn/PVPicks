import { formatCents } from "@/lib/money";

/**
 * Your side of a locked bet, in three labelled cells: which side, what you put in, and what comes back if it hits
 * (your points plus your share, from the server), or that it would wash.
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
  const cells = [
    { label: "Your side", value: side },
    { label: "In", value: formatCents(inCents) },
    "washes" in ifWin
      ? { label: "If it hits", value: "It washes" }
      : {
          label: "Back if it hits",
          value: formatCents(inCents + ifWin.upCents),
          up: ifWin.upCents,
        },
  ];
  return (
    <dl className="grid w-full grid-cols-[minmax(0,1.4fr)_minmax(0,0.8fr)_minmax(0,1.2fr)] gap-2 text-left">
      {cells.map((cell) => (
        <div key={cell.label} className="min-w-0">
          <dt className="truncate font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
            {cell.label}
          </dt>
          <dd className="flex items-baseline gap-1 truncate text-sm font-bold">
            <span className="truncate">{cell.value}</span>
            {"up" in cell && cell.up !== undefined && (
              <span className="text-[11px] font-semibold text-win">+{formatCents(cell.up)}</span>
            )}
          </dd>
        </div>
      ))}
    </dl>
  );
}

const signed = (n: number) => (n > 0 ? `+${n}` : `${n}`);

/** A team's margin against its spread, in one line: "MIL by -4 (spread +4.5) · MIL covering". */
export function MarginLine({
  team,
  margin,
  spread,
}: {
  team: string;
  margin: number;
  spread: number;
}) {
  const covering = margin + spread > 0;
  return (
    <p className="text-xs font-semibold">
      {team} by <span className="scoreboard text-sm">{signed(margin)}</span>{" "}
      <span className="text-muted-foreground">
        (spread {signed(spread)}) · {covering ? `${team} covering` : `${team} not covering`}
      </span>
    </p>
  );
}

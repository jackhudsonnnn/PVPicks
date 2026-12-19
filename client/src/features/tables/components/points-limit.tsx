/** Points limits at a table: the control hosts and members use to set one, and your own limits here. */
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Gauge } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { SettingRow, SettingsSection } from "@/components/settings";
import { LoadingList } from "@/components/loading";
import { backendErrorMessage } from "@/lib/api-client";
import { useUser } from "@/features/people";
import { formatPoints } from "@/features/settlements";
import { getMyPointsLimit, type MyPointsLimit } from "@/features/tables/api";
import { parseLimit } from "@/features/tables/rules";
import { limitLabel, myPointsLimitKey } from "@/features/tables/points-limit";
import { PanelProps, busy } from "./host-shared";

/**
 * One limit: a whole-points field, and Remove limit while one is set. The server refuses a limit below what's already riding
 * and says the lowest it can go.
 */
export function PointsLimitControl({
  label,
  valueCents,
  disabled,
  onSave,
}: {
  label: string;
  valueCents: number | null;
  disabled: boolean;
  onSave: (limitCents: number | null) => void;
}) {
  const [text, setText] = useState("");
  const [problem, setProblem] = useState<string | null>(null);
  const on = valueCents !== null;

  function save(event: React.FormEvent) {
    event.preventDefault();
    const parsed = parseLimit(text);
    if ("problem" in parsed) {
      setProblem(parsed.problem);
      return;
    }
    setProblem(null);
    setText("");
    onSave(parsed.cents);
  }

  return (
    <SettingRow icon={Gauge} label={label} description={`${limitLabel(valueCents)}.`}>
      <div className="mt-3 space-y-2">
        <form className="flex flex-wrap items-center gap-2" onSubmit={save}>
          <Input
            aria-label={label}
            inputMode="numeric"
            placeholder="Points"
            value={text}
            disabled={disabled}
            onChange={(event) => setText(event.target.value)}
            className="max-w-32"
          />
          <Button type="submit" size="sm" disabled={disabled}>
            {on ? "Change" : "Set limit"}
          </Button>
          {on && (
            <Button
              type="button"
              size="sm"
              variant="ghost"
              disabled={disabled}
              aria-label={`Remove limit: ${label}`}
              onClick={() => onSave(null)}
            >
              Remove limit
            </Button>
          )}
        </form>
        {problem && <p role="alert">{problem}</p>}
      </div>
    </SettingRow>
  );
}

const APPLIED_BY: Record<NonNullable<MyPointsLimit["appliedBy"]>, string> = {
  table: "the table's",
  host: "the host's",
  own: "yours",
};

/**
 * Your three limits at this table, which applies and the room it leaves, with your own one to set. In the host's panel
 * (`host`) it's the one points limits section: the table's limit is a control there, not a line.
 */
export function MyPointsLimitSection({ host = false, ...props }: PanelProps & { host?: boolean }) {
  const { table, tableActions } = props;
  const user = useUser();
  const query = useQuery({
    queryKey: myPointsLimitKey(user.id, table.id),
    queryFn: ({ signal }) => getMyPointsLimit(table.id, signal),
  });
  return (
    <SettingsSection
      title={host ? "Points limits" : "Your points limit"}
      info={
        <>
          <p>
            The lowest of the table's limit, the host's limit for you and your own applies. Only you
            see your own, and you can change it any time, down to what you have riding here.
          </p>
          {host && (
            <p>
              The table's limit is for everyone here, you included, and can't go below what anyone
              has riding here. To set one for a single person, open them in Members.
            </p>
          )}
        </>
      }
    >
      {/* The summary, then each limit; the table's control keeps its place while the rest loads. */}
      {query.isPending ? (
        <LoadingList label="Loading your points limit" rows={1} rowClassName="h-14" />
      ) : query.isError ? (
        <p role="alert" className="px-4 py-3.5 sm:px-5">
          {backendErrorMessage(query.error)}
        </p>
      ) : (
        <div className="space-y-1 px-4 py-3.5 text-sm sm:px-5">
          <p className="font-semibold">
            {query.data.appliedBy === null
              ? "No limit applies"
              : `${formatPoints(BigInt(query.data.roomCents ?? 0))} points of room left`}
          </p>
          <p className="text-xs text-muted-foreground">
            {query.data.appliedBy === null
              ? `You're ${formatPoints(BigInt(query.data.downCents))} points down here, counting open bets.`
              : `${formatPoints(BigInt(query.data.downCents))} down here, counting open bets, under ${APPLIED_BY[query.data.appliedBy]} limit of ${formatPoints(BigInt(query.data.effectiveCents ?? 0))}.`}
          </p>
        </div>
      )}
      {host ? (
        <PointsLimitControl
          label="This table's"
          valueCents={table.pointsLimitCents}
          disabled={busy(tableActions)}
          onSave={(limitCents) =>
            tableActions.start({
              kind: "points-limit",
              tableId: table.id,
              scope: "table",
              limitCents,
            })
          }
        />
      ) : (
        query.data && (
          <SettingRow label="This table's" description={limitLabel(query.data.tableCents)} />
        )
      )}
      {query.data && (
        <>
          <SettingRow
            label="Set for you by the host"
            description={limitLabel(query.data.hostCents)}
          />
          <PointsLimitControl
            label="Yours"
            valueCents={query.data.ownCents}
            disabled={busy(tableActions)}
            onSave={(limitCents) =>
              tableActions.start({
                kind: "points-limit",
                tableId: table.id,
                scope: "own",
                limitCents,
              })
            }
          />
        </>
      )}
    </SettingsSection>
  );
}

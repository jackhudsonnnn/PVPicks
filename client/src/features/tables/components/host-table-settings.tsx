/** The Host panel's table name and icon, switches, leaving and deletion. */
import { useEffect, useState } from "react";
import { LogOut, Trash2 } from "lucide-react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { SettingRow, SettingsSection } from "@/components/settings";
import { TABLE_EMOJIS } from "@/features/tables/emojis";
import { cn } from "@/lib/utils";
import { useFormRules } from "@/lib/app-mode";
import { textProblem } from "@/lib/form-rules";
import { BetTypesSetting } from "./bet-types-setting";
import { usePerson, useUser } from "@/features/people";
import { PanelProps, SWITCHES, busy, hasOpenBets } from "./host-shared";

export function TableDetailsSection(props: PanelProps) {
  const { table, tableActions } = props;
  const [name, setName] = useState(table.name);
  const nameRule = useFormRules()?.tableName;
  const [emoji, setEmoji] = useState(table.emoji);
  const [problem, setProblem] = useState<string | null>(null);
  useEffect(() => {
    setName(table.name);
    setEmoji(table.emoji);
  }, [table.name, table.emoji]);
  const dirty = name.trim() !== table.name || emoji !== table.emoji;
  const disabled = busy(tableActions);
  const emojis = TABLE_EMOJIS.includes(table.emoji) ? TABLE_EMOJIS : [table.emoji, ...TABLE_EMOJIS];
  return (
    <SettingsSection title="Table details">
      {/* U2Pick lives in Allowed bet types with the other bet types. */}
      {SWITCHES.filter((sw) => sw.id !== "u2pickEnabled").map((sw) => (
        <SettingRow
          key={sw.id}
          icon={sw.icon}
          htmlFor={`switch-${sw.id}`}
          label={sw.label}
          description={sw.description}
          control={
            <Switch
              id={`switch-${sw.id}`}
              checked={sw.isOn(table)}
              disabled={disabled}
              onCheckedChange={(on) =>
                tableActions.start({ kind: "settings", tableId: table.id, [sw.id]: on })
              }
            />
          }
        />
      ))}
      <BetTypesSetting {...props} />
      <form
        className="space-y-3 px-4 py-3.5 sm:px-5"
        onSubmit={(event) => {
          event.preventDefault();
          const invalid = textProblem(nameRule, name);
          setProblem(invalid);
          if (invalid || !dirty) return;
          tableActions.start({
            kind: "profile",
            tableId: table.id,
            ...(name.trim() !== table.name ? { name: name.trim() } : {}),
            ...(emoji !== table.emoji ? { emoji } : {}),
          });
        }}
      >
        <Input
          value={name}
          maxLength={80}
          onChange={(e) => setName(e.target.value)}
          aria-label="Table name"
          className="h-11 bg-sidebar"
        />
        <div className="flex flex-wrap gap-1.5" role="radiogroup" aria-label="Table icon">
          {emojis.map((e) => (
            <button
              key={e}
              type="button"
              role="radio"
              aria-checked={emoji === e}
              onClick={() => setEmoji(e)}
              aria-label={`Use ${e}`}
              className={cn(
                "flex size-9 items-center justify-center rounded-lg border bg-sidebar text-lg transition-colors",
                emoji === e ? "border-primary bg-primary/15" : "hover:border-primary/50",
              )}
            >
              {e}
            </button>
          ))}
        </div>
        {problem && (
          <p role="alert" className="text-xs text-loss">
            {problem}
          </p>
        )}
        <Button size="sm" type="submit" disabled={!dirty || disabled}>
          Save changes
        </Button>
      </form>
    </SettingsSection>
  );
}

/** Deleting is final; the chat stays readable for 90 days. */
/**
 * Leaving the table (owner decision, 2026-12-13): once no bet here is open or awaiting points settlement, like
 * removal. The host's confirm names who takes over, the most senior player (`nextHostId`, the server's pick); with
 * nobody to, the host deletes the table instead.
 */
export function LeaveTableSection({ table, bets, tableActions }: PanelProps) {
  const user = useUser();
  const hosting = table.hostId === user.id;
  const next = usePerson(table.nextHostId ?? "")?.name ?? "…";
  const stuck = hosting && !table.nextHostId;
  const allowed = !hasOpenBets(bets) && !stuck;
  return (
    <SettingsSection
      title="Leave table"
      description={
        stuck
          ? "Nobody else here could host, so delete the table instead."
          : allowed
            ? "Your bets, ledger and receipts stay. The host can add you back."
            : "Finish every active and pending bet and settle points before leaving."
      }
    >
      <div className="px-4 py-3.5 sm:px-5">
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button size="sm" variant="outline" disabled={!allowed || busy(tableActions)}>
              <LogOut /> Leave table
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>Leave {table.name}?</AlertDialogTitle>
              <AlertDialogDescription>
                {hosting ? `${next} becomes the host, as the longest-standing player here. ` : ""}
                Your bets, ledger and receipts stay.
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>Cancel</AlertDialogCancel>
              <AlertDialogAction
                onClick={() => tableActions.start({ kind: "leave", tableId: table.id })}
              >
                Leave
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      </div>
    </SettingsSection>
  );
}

export function DeleteTableSection({ table, bets, tableActions }: PanelProps) {
  const allowed = !hasOpenBets(bets);
  return (
    <SettingsSection
      title="Delete table"
      description={
        allowed
          ? "Everyone loses access. The chat stays readable for 90 days. This can't be undone."
          : "Finish every active and pending bet and settle points before deleting the table."
      }
    >
      <div className="px-4 py-3.5 sm:px-5">
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button size="sm" variant="destructive" disabled={!allowed || busy(tableActions)}>
              <Trash2 /> Delete table
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>Delete {table.name}?</AlertDialogTitle>
              <AlertDialogDescription>
                Everyone loses access to this table. Its chat stays readable for 90 days. This can't
                be undone.
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>Cancel</AlertDialogCancel>
              <AlertDialogAction
                onClick={() => tableActions.start({ kind: "delete", tableId: table.id })}
              >
                Delete
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      </div>
    </SettingsSection>
  );
}

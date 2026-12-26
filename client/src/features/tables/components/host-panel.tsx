import { plural } from "@/lib/plural";
import { useState } from "react";
import { Crown } from "lucide-react";
import { ScrollContainer } from "@/components/scroll-container";
import { SettingRow, SettingsSection } from "@/components/settings";
import { cn } from "@/lib/utils";
import { PeopleRow, PersonAvatar, usePerson, useUser } from "@/features/people";
import { CopyLinkButton } from "@/features/social";
import { ActionStatus } from "@/components/action-status";
import { withSentChanges } from "@/features/tables/sent-changes";
import { PERMISSIONS, PanelProps, SWITCHES } from "./host-shared";
import { PointsSection, SettleSection } from "./host-settle";
import { DeleteTableSection, LeaveTableSection, TableDetailsSection } from "./host-table-settings";
import { AddPlayersSection, MemberCard, MemberSettingsDialog } from "./host-members";

/**
 * The host's tools: a table invite link to copy, Settle (starting points, top-ups, Settle table, Settled ticks), table details, members (making
 * them the host is in their popup), adding players, leave, delete.
 */
export function HostPanel(props: PanelProps) {
  const { table: served, tableActions, className } = props;
  // What the host just did shows at once; the server's answer replaces it.
  const table = withSentChanges(served, tableActions.sending);
  const panel = { ...props, table };
  const [openId, setOpenId] = useState<string | null>(null);
  // The host, then the newest first (the server lists them as they joined), so whoever you add shows up in view.
  const members = [...table.memberIds]
    .reverse()
    .sort((a, b) => Number(b === table.hostId) - Number(a === table.hostId));
  return (
    <ScrollContainer isVisible={false} className={cn("space-y-4 p-4", className)}>
      <ActionStatus
        actions={tableActions}
        pendingText="A table change may not have been saved."
        checkText="Check the table's members and settings first."
      />
      <div className="flex items-center justify-between gap-3 rounded-2xl border bg-surface py-1.5 pl-4 pr-2 sm:pl-5">
        <p className="text-sm font-semibold">Invite someone with a link</p>
        <CopyLinkButton tableId={table.id} label="Copy a table invite link" />
      </div>
      <SettleSection {...panel} />
      <TableDetailsSection {...panel} />
      <SettingsSection title="Members" description={plural(table.memberIds.length, "member")}>
        <div className="px-4 py-3 sm:px-5">
          {/* Up to 500 members: the row mounts them 20 at a time as you scroll. */}
          <PeopleRow
            ids={members}
            label="Members"
            row={(id) => (
              <MemberCard
                id={id}
                adding={!served.memberIds.includes(id)}
                onOpen={() => setOpenId(id)}
                {...panel}
              />
            )}
          />
        </div>
      </SettingsSection>
      <MemberSettingsDialog
        {...panel}
        userId={openId}
        onOpenChange={(o) => !o && setOpenId(null)}
      />
      <AddPlayersSection {...panel} />
      <LeaveTableSection {...panel} />
      <DeleteTableSection {...panel} />
    </ScrollContainer>
  );
}

export function PersonLabel({ id }: { id: string }) {
  return <>{usePerson(id)?.name ?? "…"}</>;
}

function OnOff({ on }: { on: boolean }) {
  return (
    <span className={cn("text-sm font-bold", on ? "text-primary" : "text-muted-foreground")}>
      {on ? "On" : "Off"}
    </span>
  );
}

/** Your points and results here, the table's host settings and your permissions (read-only). */
export function AboutPanel(props: PanelProps) {
  const user = useUser();
  const { table, tableActions, className } = props;
  const off = table.disabledPermissions[user.id] ?? [];
  return (
    <ScrollContainer isVisible={false} className={cn("space-y-4 p-4", className)}>
      <ActionStatus
        actions={tableActions}
        pendingText="Your change may not have been saved."
        checkText="Check whether you're still at this table first."
      />
      <PointsSection {...props} />
      <SettingsSection title="Host settings">
        <div className="flex items-center gap-2.5 px-4 py-3.5 text-sm sm:px-5">
          <PersonAvatar id={table.hostId} size="sm" />
          <span className="min-w-0 flex-1 break-words font-semibold">
            <PersonLabel id={table.hostId} />
          </span>
          <Crown className="size-4 text-primary" aria-label="Host" />
        </div>
        {SWITCHES.map((sw) => (
          <SettingRow
            key={sw.id}
            label={sw.label}
            description={sw.description}
            control={<OnOff on={sw.isOn(table)} />}
          />
        ))}
      </SettingsSection>
      <SettingsSection title="Your permissions">
        {PERMISSIONS.map((p) => (
          <SettingRow
            key={p.id}
            label={p.label}
            description={p.description}
            control={<OnOff on={!off.includes(p.id)} />}
          />
        ))}
      </SettingsSection>
      <LeaveTableSection {...props} />
    </ScrollContainer>
  );
}

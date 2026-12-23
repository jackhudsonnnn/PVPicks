import { plural } from "@/lib/plural";
import { useState } from "react";
import { Crown } from "lucide-react";
import { AnimatedItem, AnimatedList } from "@/components/animated-list";
import { ScrollContainer } from "@/components/scroll-container";
import { PageEdge } from "@/components/client-pages";
import { useClientPages } from "@/components/use-client-pages";
import { SettingRow, SettingsSection } from "@/components/settings";
import { cn } from "@/lib/utils";
import { PersonAvatar, usePerson, useUser } from "@/features/people";
import { ActionStatus } from "@/components/action-status";
import { PERMISSIONS, PanelProps, SWITCHES } from "./host-shared";
import { PointsSection, SettleSection } from "./host-settle";
import { DeleteTableSection, LeaveTableSection, TableDetailsSection } from "./host-table-settings";
import { AddPlayersSection, MemberButton, MemberSettingsDialog } from "./host-members";

/**
 * The host's tools: Settle (starting points, top-ups, Settle table, Settled ticks), table details, members (making
 * them the host is in their popup), adding players, leave, delete.
 */
export function HostPanel(props: PanelProps) {
  const { table, tableActions, className } = props;
  const [openId, setOpenId] = useState<string | null>(null);
  const members = [...table.memberIds].sort(
    (a, b) => Number(b === table.hostId) - Number(a === table.hostId),
  );
  // Up to 500 members: mount them 20 at a time as you scroll.
  const memberPages = useClientPages(members);
  return (
    <ScrollContainer isVisible={false} className={cn("space-y-4 p-4", className)}>
      <ActionStatus
        actions={tableActions}
        pendingText="A table change may not have been saved."
        checkText="Check the table's members and settings first."
      />
      <SettleSection {...props} />
      <TableDetailsSection {...props} />
      <SettingsSection title="Members" description={plural(table.memberIds.length, "member")}>
        <ScrollContainer isVisible={false} className="max-h-80">
          <ul className="divide-y">
            <AnimatedList>
              {memberPages.shown.map((id) => (
                <AnimatedItem as="li" key={id}>
                  <MemberButton id={id} onOpen={() => setOpenId(id)} {...props} />
                </AnimatedItem>
              ))}
            </AnimatedList>
          </ul>
          {memberPages.hasMore && (
            <PageEdge onMore={memberPages.more} label="More members" className="my-2 w-full" />
          )}
        </ScrollContainer>
      </SettingsSection>
      <MemberSettingsDialog
        {...props}
        userId={openId}
        onOpenChange={(o) => !o && setOpenId(null)}
      />
      <AddPlayersSection {...props} />
      <LeaveTableSection {...props} />
      <DeleteTableSection {...props} />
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

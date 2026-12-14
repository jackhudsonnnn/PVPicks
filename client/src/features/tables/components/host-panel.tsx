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
import { PERMISSIONS, PanelProps, SWITCHES, busy } from "./host-shared";
import { SettleSection, SettlementPreview } from "./host-settle";
import {
  DeleteTableSection,
  LeaveTableSection,
  QuickPicksSection,
  TableDetailsSection,
} from "./host-table-settings";
import { AddPlayersSection, MemberButton, MemberSettingsDialog } from "./host-members";
import { MyPointsLimitSection, PointsLimitControl } from "./points-limit";

/**
 * The host's tools: settle points, table details, the table's points limit, members (each member's limit and making
 * them the host are in their popup), adding players, your own limit, Quick Picks, leave, delete.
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
      <SettingsSection
        title="Points limit"
        description="For everyone here, you included. Set one for a single person from Members."
      >
        <PointsLimitControl
          label="This table's"
          description="It can't go below what anyone has riding here."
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
      </SettingsSection>
      <SettingsSection
        title="Members"
        description={`${plural(table.memberIds.length, "member")}. Tap someone to change their permissions or make them the host.`}
      >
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
      <MyPointsLimitSection {...props} />
      <QuickPicksSection {...props} />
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

/** The table's host settings and your permissions (read-only), your points limit and where settlement stands. */
export function AboutPanel(props: PanelProps) {
  const user = useUser();
  const { table, tableActions, className } = props;
  const off = table.disabledPermissions[user.id] ?? [];
  return (
    <ScrollContainer isVisible={false} className={cn("space-y-4 p-4", className)}>
      <ActionStatus
        actions={tableActions}
        pendingText="Your change may not have been saved."
        checkText="Check your points limit and whether you're still at this table first."
      />
      <MyPointsLimitSection {...props} />
      <SettingsSection title="Host settings" description="Only the host can change these.">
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
        <SettingRow
          label="Quick Picks"
          description="Bets shared between tables. Each table only bets among itself."
          control={<OnOff on={table.quickPicksEnabled} />}
        />
      </SettingsSection>
      <SettingsSection
        title="Your permissions"
        description="The host can turn these off for you at this table."
      >
        {PERMISSIONS.map((p) => (
          <SettingRow
            key={p.id}
            label={p.label}
            description={p.description}
            control={<OnOff on={!off.includes(p.id)} />}
          />
        ))}
      </SettingsSection>
      <SettingsSection title="If settled now" description="Everyone's points net through the host.">
        <div className="space-y-3 px-4 py-3.5 sm:px-5">
          <SettlementPreview {...props} />
        </div>
      </SettingsSection>
      <LeaveTableSection {...props} />
    </ScrollContainer>
  );
}

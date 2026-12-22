/** The Host panel's members: roles and permissions per member, and adding players. */
import { plural } from "@/lib/plural";
import { useRef } from "react";
import { ChevronRight, Crown, Heart, Plus, UserMinus } from "lucide-react";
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
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Switch } from "@/components/ui/switch";
import { AnimatedItem, AnimatedList } from "@/components/animated-list";
import { ScrollContainer } from "@/components/scroll-container";
import { PageEdge } from "@/components/client-pages";
import { useClientPages } from "@/components/use-client-pages";
import { SettingRow, SettingsSection } from "@/components/settings";
import { PersonAvatar, usePerson, useUser } from "@/features/people";
import { addableFollowers } from "@/features/tables/rules";
import { refusedAddsKey } from "@/features/tables/actions";
import { useQuery } from "@tanstack/react-query";
import { useRelationships } from "@/features/social";
import { PERMISSIONS, PanelProps, busy, hasOpenBets } from "./host-shared";
import { PersonLabel } from "./host-panel";
import { PointsLimitControl } from "./points-limit";
import { ActionStatus } from "@/components/action-status";
import { ConfirmAction } from "@/components/confirm-action";
import { LoadingList } from "@/components/loading";

export function MemberButton({
  id,
  onOpen,
  table,
}: PanelProps & { id: string; onOpen: () => void }) {
  const person = usePerson(id);
  const host = table.hostId === id;
  const limits = table.disabledPermissions[id]?.length ?? 0;
  return (
    <button
      type="button"
      onClick={onOpen}
      className="flex w-full items-center gap-3 px-4 py-2.5 text-left transition-colors hover:bg-surface-raised sm:px-5"
    >
      <PersonAvatar id={id} size="sm" className="ring-surface" />
      <span className="min-w-0 flex-1">
        <span className="flex flex-wrap items-center gap-1.5 break-words text-sm font-semibold">
          {person?.name ?? "…"}
          {host && <Crown className="size-3.5 shrink-0 text-primary" aria-label="Host" />}
        </span>
        <span className="block font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
          {host ? "Host" : "Member"}
          {limits > 0 && <span className="text-status-pending">, {plural(limits, "limit")}</span>}
        </span>
      </span>
      <ChevronRight className="size-4 shrink-0 text-muted-foreground" />
    </button>
  );
}

/**
 * The host's popup for one member: their permissions and points limit, making them the host (after a confirm) and
 * removing them from the table.
 */
export function MemberSettingsDialog({
  userId,
  onOpenChange,
  ...props
}: PanelProps & { userId: string | null; onOpenChange: (open: boolean) => void }) {
  const user = useUser();
  const { table, bets, tableActions } = props;
  const focusPermissions = useRef(false);
  const open = !!userId && table.memberIds.includes(userId);
  const id = userId ?? user.id;
  const person = usePerson(id);
  const name = person?.name ?? "…";
  const you = id === user.id;
  const host = table.hostId === id;
  const disabled = busy(tableActions);
  const canLimit = !host;
  const off = table.disabledPermissions[id] ?? [];
  const removalBlocked = hasOpenBets(bets);

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="flex max-h-[90dvh] flex-col gap-0 overflow-hidden p-0 sm:max-w-md">
        <DialogHeader className="flex-row items-center gap-3 space-y-0 border-b px-5 py-4 text-left">
          <PersonAvatar id={id} size="md" />
          <div className="min-w-0">
            <DialogTitle className="flex flex-wrap items-center gap-1.5 break-words">
              {name}
              {host && <Crown className="size-4 shrink-0 text-primary" aria-label="Host" />}
            </DialogTitle>
            <DialogDescription className="font-mono text-[11px] uppercase tracking-wider">
              {host ? "Host" : "Member"}
            </DialogDescription>
          </div>
        </DialogHeader>
        <ScrollContainer isVisible={false} className="min-h-0 flex-1 space-y-4 p-4">
          {/* Also shown here: the dialog covers the copy in the Host panel. */}
          <ActionStatus
            actions={tableActions}
            pendingText="A table change may not have been saved."
            checkText="Check this member's settings first."
          />
          {!you && (
            <SettingsSection
              title="Host"
              description="A table has one host, who changes its settings, adds and removes players and settles points."
            >
              <div className="px-4 py-3.5 sm:px-5">
                <AlertDialog>
                  <AlertDialogTrigger asChild>
                    <Button size="sm" variant="outline" disabled={disabled}>
                      <Crown /> Make host
                    </Button>
                  </AlertDialogTrigger>
                  <AlertDialogContent>
                    <AlertDialogHeader>
                      <AlertDialogTitle>Make {name} the host?</AlertDialogTitle>
                      <AlertDialogDescription>
                        You become a member and only they can make you host again. They settle
                        results from now on; settle-ups you already made stay with you.
                      </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                      <AlertDialogCancel>Cancel</AlertDialogCancel>
                      <AlertDialogAction
                        onClick={() => {
                          tableActions.start({ kind: "host", tableId: table.id, userId: id });
                          onOpenChange(false);
                        }}
                      >
                        Make host
                      </AlertDialogAction>
                    </AlertDialogFooter>
                  </AlertDialogContent>
                </AlertDialog>
              </div>
            </SettingsSection>
          )}
          <SettingsSection
            title="Permissions"
            description={
              canLimit
                ? `Turn things off for ${name} at this table. Only you and they see this.`
                : "The host can always do everything."
            }
          >
            {PERMISSIONS.map((p) => (
              <SettingRow
                key={p.id}
                icon={p.icon}
                htmlFor={`perm-${p.id}`}
                label={p.label}
                description={p.description}
                disabled={!canLimit}
                control={
                  <Switch
                    id={`perm-${p.id}`}
                    checked={!off.includes(p.id)}
                    disabled={!canLimit || disabled}
                    onCheckedChange={(enabled) =>
                      tableActions.start({
                        kind: "permission",
                        tableId: table.id,
                        userId: id,
                        permission: p.id,
                        enabled,
                      })
                    }
                  />
                }
              />
            ))}
          </SettingsSection>
          <SettingsSection
            title="Points limit"
            info={
              <p>
                {you
                  ? "Only you see this. The lowest of the table's, this one and your own applies. It can't go below what you have riding here."
                  : `Only you and ${name} see this. The lowest of the table's, this one and their own applies. It can't go below what they have riding here.`}
              </p>
            }
          >
            <PointsLimitControl
              label={you ? "For you" : `For ${name}`}
              valueCents={table.memberPointsLimits?.[id] ?? null}
              disabled={disabled}
              onSave={(limitCents) =>
                tableActions.start({
                  kind: "points-limit",
                  tableId: table.id,
                  scope: "member",
                  userId: id,
                  limitCents,
                })
              }
            />
          </SettingsSection>
          {!you && (
            <AlertDialog>
              <AlertDialogTrigger asChild>
                <Button
                  variant="outline"
                  className="w-full text-loss hover:text-loss"
                  disabled={disabled}
                >
                  <UserMinus /> Remove from table
                </Button>
              </AlertDialogTrigger>
              <AlertDialogContent
                onCloseAutoFocus={(event) => {
                  if (focusPermissions.current) {
                    event.preventDefault();
                    focusPermissions.current = false;
                    const control = document.getElementById("perm-bets");
                    control?.scrollIntoView({ block: "center" });
                    control?.focus();
                  }
                }}
              >
                <AlertDialogHeader>
                  <AlertDialogTitle>Remove {name}?</AlertDialogTitle>
                  <AlertDialogDescription>
                    {removalBlocked
                      ? "Members can't be removed while bets are active, pending or awaiting points settlement. You can turn off their permissions instead."
                      : `They leave ${table.name} right away. Their bets, ledger and receipts stay. You can add them back later.`}
                  </AlertDialogDescription>
                </AlertDialogHeader>
                <AlertDialogFooter>
                  <AlertDialogCancel>Cancel</AlertDialogCancel>
                  {removalBlocked ? (
                    <AlertDialogCancel onClick={() => (focusPermissions.current = true)}>
                      Adjust permissions
                    </AlertDialogCancel>
                  ) : (
                    <AlertDialogAction
                      onClick={() => {
                        tableActions.start({ kind: "remove", tableId: table.id, userId: id });
                        onOpenChange(false);
                      }}
                    >
                      Remove
                    </AlertDialogAction>
                  )}
                </AlertDialogFooter>
              </AlertDialogContent>
            </AlertDialog>
          )}
        </ScrollContainer>
      </DialogContent>
    </Dialog>
  );
}

/**
 * Friends and followers who aren't here yet; their settings decide whether they join, get a request or can't be
 * added. Someone with a request from you shows as Requested (the server's `invitedIds`), and someone an add was just
 * refused for as Can't add (this visit's answers); neither is in the All buttons.
 */
export function AddPlayersSection({ table, tableActions }: PanelProps) {
  const user = useUser();
  const relationships = useRelationships(user.id);
  const data = relationships.data;
  const candidates = data ? addableFollowers(table, data.followerIds, data.blockedIds) : [];
  const requested = new Set(table.invitedIds ?? []);
  // Kept in the query cache by the add action; nothing to fetch.
  const refused = new Set(
    useQuery({
      queryKey: refusedAddsKey(user.id, table.id),
      queryFn: () => [] as string[],
      enabled: false,
    }).data ?? [],
  );
  const stateOf = (id: string) =>
    requested.has(id) ? "Requested" : refused.has(id) ? "Can't add" : null;
  const askable = candidates.filter((id) => stateOf(id) === null);
  const isFriend = (id: string) => data?.followingIds.includes(id) ?? false;
  const friends = askable.filter(isFriend);
  const candidatePages = useClientPages(candidates);
  const disabled = busy(tableActions);
  const add = (userIds: string[]) =>
    tableActions.start({ kind: "add", tableId: table.id, userIds });
  return (
    <SettingsSection title="Add players">
      <div className="grid grid-cols-2 gap-2 px-4 py-3 sm:px-5">
        <ConfirmAction
          label={
            <>
              <Heart /> All friends ({friends.length})
            </>
          }
          title={`Add ${friends.length === 1 ? "" : "all "}${plural(friends.length, "friend")}?`}
          description={`Friends join ${table.name} right away, get a request or aren't added, as their own settings say.`}
          confirmLabel={`Add ${friends.length}`}
          disabled={friends.length === 0 || disabled}
          onConfirm={() => add(friends)}
        />
        <ConfirmAction
          label={
            <>
              <Plus /> All followers ({askable.length})
            </>
          }
          title={`Add ${askable.length === 1 ? "" : "all "}${plural(askable.length, "follower")}?`}
          description={`Followers join ${table.name} right away, get a request or aren't added, as their own settings say.`}
          confirmLabel={`Add ${askable.length}`}
          disabled={askable.length === 0 || disabled}
          onConfirm={() => add(askable)}
        />
      </div>
      {relationships.isPending ? (
        <LoadingList
          label="Loading people"
          rows={3}
          rowClassName="h-10"
          className="px-4 py-4 sm:px-5"
        />
      ) : candidates.length === 0 ? (
        <p className="px-4 py-4 text-sm text-muted-foreground sm:px-5">
          Everyone who follows you is already here.
        </p>
      ) : (
        <ScrollContainer isVisible={false} className="max-h-72">
          <ul className="divide-y">
            <AnimatedList>
              {candidatePages.shown.map((id) => (
                <AnimatedItem
                  as="li"
                  key={id}
                  className="flex items-center gap-3 px-4 py-2.5 sm:px-5"
                >
                  <PersonAvatar id={id} size="sm" className="ring-surface" />
                  <span className="min-w-0 flex-1">
                    <span className="block break-words text-sm font-semibold">
                      <PersonLabel id={id} />
                    </span>
                    <span className="flex items-center gap-1 font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
                      {isFriend(id) ? (
                        <>
                          <Heart className="size-3 text-primary" /> Friend
                        </>
                      ) : (
                        "Follows you"
                      )}
                    </span>
                  </span>
                  {stateOf(id) ? (
                    <span className="flex h-8 items-center px-1 font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
                      {stateOf(id)}
                    </span>
                  ) : (
                    <Button
                      size="sm"
                      variant="outline"
                      className="h-8 px-2.5 text-xs"
                      disabled={disabled}
                      onClick={() => add([id])}
                    >
                      <Plus /> Add
                    </Button>
                  )}
                </AnimatedItem>
              ))}
            </AnimatedList>
          </ul>
          {candidatePages.hasMore && (
            <PageEdge
              onMore={candidatePages.more}
              label="More followers"
              className="mx-4 my-2 w-[calc(100%-2rem)]"
            />
          )}
        </ScrollContainer>
      )}
    </SettingsSection>
  );
}

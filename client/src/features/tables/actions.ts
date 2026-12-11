import { useQueryClient } from "@tanstack/react-query";
import { z } from "zod";
import { useUser } from "@/features/people";
import { userKey, keys } from "@/lib/query-keys";
import { idSchema } from "@/lib/api-client";
import { useRetryableMutation } from "@/lib/mutation";
import {
  BET_TYPE_LEAGUES,
  BET_TYPE_SPORTS_MODES,
  addMembers,
  createTable,
  deleteTable,
  removeMember,
  rotateQuickPickCode,
  setHost,
  setQuickPickSharing,
  setQuickPicksEnabled,
  setPermission,
  updateTableProfile,
  updateTableSettings,
  type MemberOutcome,
} from "./api";

const uuid = idSchema;
const name = z.string().trim().min(1).max(160);
const emoji = z.string().min(1).max(32);
const intentSchema = z.discriminatedUnion("kind", [
  z.object({
    kind: z.literal("create"),
    name,
    emoji,
    memberIds: z.array(uuid).max(100),
  }),
  z.object({
    kind: z.literal("profile"),
    tableId: uuid,
    name: name.optional(),
    emoji: emoji.optional(),
  }),
  z.object({
    kind: z.literal("settings"),
    tableId: uuid,
    hostsOnlyBets: z.boolean().optional(),
    u2pickEnabled: z.boolean().optional(),
    pollsEnabled: z.boolean().optional(),
    jackblackAccess: z.enum(["hosts", "everyone", "off"]).optional(),
    holdemAccess: z.enum(["hosts", "everyone", "off"]).optional(),
    sportsModesOff: z.array(z.enum(BET_TYPE_SPORTS_MODES)).optional(),
    leaguesOff: z.array(z.enum(BET_TYPE_LEAGUES)).optional(),
  }),
  z.object({ kind: z.literal("delete"), tableId: uuid }),
  z.object({ kind: z.literal("add"), tableId: uuid, userIds: z.array(uuid).min(1).max(100) }),
  z.object({ kind: z.literal("remove"), tableId: uuid, userId: uuid }),
  z.object({ kind: z.literal("host"), tableId: uuid, userId: uuid, host: z.boolean() }),
  z.object({
    kind: z.literal("permission"),
    tableId: uuid,
    userId: uuid,
    permission: z.enum(["bets", "text", "react", "gifs", "polls"]),
    enabled: z.boolean(),
  }),
  z.object({ kind: z.literal("quickpicks"), tableId: uuid, enabled: z.boolean() }),
  z.object({ kind: z.literal("sharing"), tableId: uuid, sharing: z.boolean() }),
  z.object({ kind: z.literal("rotate"), tableId: uuid }),
]);

/** "2 added, 1 invited, 1 couldn't be added" for the people a host asked to add. */
export function describeOutcomes(outcomes: MemberOutcome[]): string {
  const count = (kind: MemberOutcome["outcome"]) =>
    outcomes.filter((outcome) => outcome.outcome === kind).length;
  const parts = [
    count("added") && `${count("added")} added`,
    count("invited") && `${count("invited")} invited`,
    count("not_added") && `${count("not_added")} couldn't be added`,
  ].filter(Boolean);
  return parts.join(", ");
}

/**
 * Table creation and management, with the same retry-key safety as bets and receipts. After a delete only the table
 * list reloads (the deleted table's queries would just fail) and `onDeleted` runs; anything else reloads all your data.
 */
export function useTableActions(onDeleted?: () => void) {
  const user = useUser();
  const queryClient = useQueryClient();
  return useRetryableMutation({
    storageKey: `p2picks:table-action:${user.id}`,
    intentSchema,
    refresh: async (intent) => {
      if (intent.kind !== "delete")
        return queryClient.invalidateQueries({ queryKey: userKey(user.id) });
      await queryClient.invalidateQueries({ queryKey: keys.tables(user.id) });
      onDeleted?.();
    },
    checkDescription: "your tables and their members",
    execute: async (intent, key) => {
      switch (intent.kind) {
        case "create": {
          const result = await createTable(
            { name: intent.name, emoji: intent.emoji, memberIds: intent.memberIds },
            key,
          );
          const people = describeOutcomes(result.outcomes);
          return `Table created${people ? `: ${people}` : ""}.`;
        }
        case "profile": {
          const { kind: _kind, tableId, ...change } = intent;
          await updateTableProfile(tableId, change, key);
          return "Table updated.";
        }
        case "settings": {
          const { kind: _kind, tableId, ...change } = intent;
          await updateTableSettings(tableId, change, key);
          return "Settings saved.";
        }
        case "delete":
          await deleteTable(intent.tableId, key);
          return "Table deleted. Its chat stays readable for 90 days.";
        case "add": {
          const outcomes = await addMembers(intent.tableId, intent.userIds, key);
          return `${describeOutcomes(outcomes) || "No change"}.`;
        }
        case "remove":
          await removeMember(intent.tableId, intent.userId, key);
          return "Member removed.";
        case "host":
          await setHost(intent.tableId, intent.userId, intent.host, key);
          return intent.host ? "They are now a host." : "They are no longer a host.";
        case "permission":
          await setPermission(
            intent.tableId,
            intent.userId,
            intent.permission,
            intent.enabled,
            key,
          );
          return "Permission saved.";
        case "quickpicks":
          await setQuickPicksEnabled(intent.tableId, intent.enabled, key);
          return intent.enabled ? "Quick Picks on." : "Quick Picks off.";
        case "sharing":
          await setQuickPickSharing(intent.tableId, intent.sharing, key);
          return intent.sharing ? "Sharing your code." : "Sharing stopped.";
        case "rotate": {
          const code = await rotateQuickPickCode(intent.tableId, key);
          return `New code: ${code}. Old subscribers were disconnected.`;
        }
      }
    },
  });
}

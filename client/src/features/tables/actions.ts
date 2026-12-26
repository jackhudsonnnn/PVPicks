import { useQueryClient } from "@tanstack/react-query";
import { z } from "zod";
import { useUser } from "@/features/people";
import { userKey, keys } from "@/lib/query-keys";
import { idSchema } from "@/lib/api-client";
import { formatCents } from "@/lib/money";
import { useRetryableMutation } from "@/lib/mutation";
import {
  BET_TYPE_LEAGUES,
  BET_TYPE_SPORTS_MODES,
  addMembers,
  createTable,
  deleteTable,
  removeMember,
  handOverHost,
  setPermission,
  setStandingSettled,
  setStartingPoints,
  settleTable,
  topUpMember,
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
    startingPointsCents: z.number().int().positive(),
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
    jackblackEnabled: z.boolean().optional(),
    holdemEnabled: z.boolean().optional(),
    sportsModesOff: z.array(z.enum(BET_TYPE_SPORTS_MODES)).optional(),
    leaguesOff: z.array(z.enum(BET_TYPE_LEAGUES)).optional(),
  }),
  z.object({ kind: z.literal("delete"), tableId: uuid }),
  z.object({ kind: z.literal("add"), tableId: uuid, userIds: z.array(uuid).min(1).max(100) }),
  z.object({ kind: z.literal("remove"), tableId: uuid, userId: uuid }),
  z.object({ kind: z.literal("host"), tableId: uuid, userId: uuid }),
  z.object({ kind: z.literal("leave"), tableId: uuid }),
  z.object({
    kind: z.literal("permission"),
    tableId: uuid,
    userId: uuid,
    permission: z.enum(["bets", "text", "react", "gifs", "polls"]),
    enabled: z.boolean(),
  }),
  z.object({ kind: z.literal("settle"), tableId: uuid }),
  z.object({ kind: z.literal("top-up"), tableId: uuid, userId: uuid }),
  z.object({
    kind: z.literal("starting-points"),
    tableId: uuid,
    startingPointsCents: z.number().int().positive(),
  }),
  z.object({ kind: z.literal("settled"), standingId: uuid, settled: z.boolean() }),
]);

export type TableIntent = z.infer<typeof intentSchema>;

/**
 * What the host's tools show at once (`withSentChanges`): easy to undo, and what the host asked for is what they'll
 * see. The rest waits for the server: it moves points, can't be undone, or its result is the server's to work out.
 */
const SHOWN_AT_ONCE: TableIntent["kind"][] = ["add", "remove", "permission", "settings", "settled"];

/**
 * What came of the people a host asked to add, one sentence per outcome ("1 added. Request sent: their settings say
 * Request."). A follower whose Closed setting, frozen account or own limits stop the add gets one message for all
 * three, so a host can't tell a freeze from a setting (owner decision, 2026-12-22). `changed`: someone joined or got
 * a request.
 */
export function describeOutcomes(outcomes: MemberOutcome[]): { text: string; changed: boolean } {
  const count = (kind: MemberOutcome["outcome"]) =>
    outcomes.filter((outcome) => outcome.outcome === kind).length;
  const added = count("added");
  const invited = count("invited");
  const notAccepting = count("not_accepting");
  const other = count("not_added");
  const text = [
    added && `${added} added.`,
    invited &&
      (invited === 1
        ? "Request sent: their settings say Request."
        : `${invited} requests sent: their settings say Request.`),
    notAccepting &&
      (notAccepting === 1
        ? "Not added: they aren't taking table adds right now."
        : `${notAccepting} not added: they aren't taking table adds right now.`),
    other && `${other} couldn't be added.`,
  ]
    .filter(Boolean)
    .join(" ");
  return { text, changed: added + invited > 0 };
}

/** Who a host's adds were refused for at a table in this visit, so Add players shows them as Can't add. */
export const refusedAddsKey = (userId: string, tableId: string) =>
  userKey(userId, tableId, "refused-adds");

/**
 * Table creation and management, with the same retry-key safety as bets. After a delete or a leave only
 * the table list reloads (the table's queries would just fail) and `onGone` runs; anything else reloads all your data.
 */
export function useTableActions(onGone?: () => void) {
  const user = useUser();
  const queryClient = useQueryClient();
  return useRetryableMutation({
    storageKey: `p2picks:table-action:${user.id}`,
    intentSchema,
    refresh: async (intent) => {
      if (intent.kind !== "delete" && intent.kind !== "leave")
        return queryClient.invalidateQueries({ queryKey: userKey(user.id) });
      await queryClient.invalidateQueries({ queryKey: keys.tables(user.id) });
      onGone?.();
    },
    checkDescription: "your tables and their members",
    lineUp: (intent) => SHOWN_AT_ONCE.includes(intent.kind),
    execute: async (intent, key) => {
      switch (intent.kind) {
        case "create": {
          const result = await createTable(
            {
              name: intent.name,
              emoji: intent.emoji,
              startingPointsCents: intent.startingPointsCents,
              memberIds: intent.memberIds,
            },
            key,
          );
          const people = describeOutcomes(result.outcomes).text;
          return `Table created.${people ? ` ${people}` : ""}`;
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
          const refused = outcomes
            .filter((o) => o.outcome === "not_accepting" || o.outcome === "not_added")
            .map((o) => o.userId);
          if (refused.length > 0)
            queryClient.setQueryData<string[]>(
              refusedAddsKey(user.id, intent.tableId),
              (old = []) => [...new Set([...old, ...refused])],
            );
          const { text, changed } = describeOutcomes(outcomes);
          // A plain toast when nobody joined or got a request: nothing to celebrate.
          return changed ? text : { text: text || "No change.", neutral: true };
        }
        case "remove":
          await removeMember(intent.tableId, intent.userId, key);
          return "Member removed.";
        case "host":
          await handOverHost(intent.tableId, intent.userId, key);
          return "They're the host now.";
        case "leave":
          await removeMember(intent.tableId, user.id, key);
          return "You left the table.";
        case "permission":
          await setPermission(
            intent.tableId,
            intent.userId,
            intent.permission,
            intent.enabled,
            key,
          );
          return "Permission saved.";
        case "settle":
          await settleTable(intent.tableId, key);
          return "Table settled. Everyone is back at the starting points.";
        case "top-up": {
          const { amountCents } = await topUpMember(intent.tableId, intent.userId, key);
          return `Topped up ${formatCents(amountCents)}.`;
        }
        case "starting-points":
          await setStartingPoints(intent.tableId, intent.startingPointsCents, key);
          return "Starting points saved.";
        case "settled":
          await setStandingSettled(intent.standingId, intent.settled, key);
          return intent.settled ? "Marked as settled." : "No longer marked as settled.";
      }
    },
  });
}

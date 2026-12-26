import { useQueryClient } from "@tanstack/react-query";
import { z } from "zod";
import { useUser } from "@/features/people";
import { userKey } from "@/lib/query-keys";
import { idSchema } from "@/lib/api-client";
import { useRetryableMutation } from "@/lib/mutation";
import { respondToInvite, setBlock, setFollow, submitReport } from "./api";

const uuid = idSchema;
const intentSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("follow"), userId: uuid, follow: z.boolean() }),
  z.object({ kind: z.literal("block"), userId: uuid, block: z.boolean() }),
  z.object({
    kind: z.literal("report"),
    targetId: uuid,
    reason: z.enum(["harassment", "settlement", "spam", "offensive", "other"]),
    note: z.string().max(500),
    tableId: uuid.optional(),
    messageId: uuid.optional(),
    betId: uuid.optional(),
  }),
]);

export type SocialIntent = z.infer<typeof intentSchema>;

/** Following, blocking and reports, with retry-key safety. Invitations have their own ({@link useInviteActions}). */
export function useSocialActions() {
  const user = useUser();
  const queryClient = useQueryClient();
  return useRetryableMutation({
    storageKey: `p2picks:social-action:${user.id}`,
    intentSchema,
    // Follows and blocks change members, chat and invites too, so all your data reloads.
    refresh: () => queryClient.invalidateQueries({ queryKey: userKey(user.id) }),
    checkDescription: "your follows, blocks and reports",
    // Follows and blocks show at once (`withSentRelationships`).
    lineUp: (intent) => intent.kind !== "report",
    execute: async (intent, key) => {
      if (intent.kind === "follow") {
        await setFollow(intent.userId, intent.follow, key);
        return intent.follow ? "Following." : "Unfollowed.";
      }
      if (intent.kind === "block") {
        await setBlock(intent.userId, intent.block, key);
        return intent.block
          ? "Blocked. They can't see your messages, add you or be added by you."
          : "Unblocked. Follows are not restored.";
      }
      const { kind: _kind, ...report } = intent;
      await submitReport(report, key);
      return "Report sent. Thanks for telling us.";
    },
  });
}

const inviteIntentSchema = z.object({
  kind: z.literal("invite"),
  inviteId: uuid,
  tableId: uuid,
  accept: z.boolean(),
});

/**
 * Accepting or declining table requests, with retry-key safety. Its own storage key, so the sidebar's requests can
 * answer while a page's social actions (table page, Friends) are mounted too; mount one at a time. `onJoined` runs
 * after an accept goes through (it opens the table).
 */
export function useInviteActions(onJoined?: (tableId: string) => void) {
  const user = useUser();
  const queryClient = useQueryClient();
  return useRetryableMutation({
    storageKey: `p2picks:invite-action:${user.id}`,
    intentSchema: inviteIntentSchema,
    refresh: () => queryClient.invalidateQueries({ queryKey: userKey(user.id) }),
    checkDescription: "your tables and requests",
    // An answered request leaves the list at once (`unanswered`); accepting opens the table, so only a decline lines up.
    lineUp: (intent) => !intent.accept,
    execute: async (intent, key) => {
      await respondToInvite(intent.inviteId, intent.accept, key);
      if (intent.accept) onJoined?.(intent.tableId);
      return intent.accept ? "Joined the table." : "Request declined.";
    },
  });
}

export type InviteActions = ReturnType<typeof useInviteActions>;

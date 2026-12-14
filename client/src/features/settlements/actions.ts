import { useQueryClient } from "@tanstack/react-query";
import { z } from "zod";
import { useUser } from "@/features/people";
import { keys } from "@/lib/query-keys";
import { idSchema } from "@/lib/api-client";
import { useRetryableMutation } from "@/lib/mutation";
import { acceptSettle, acknowledgeReview, createSettle, rejectSettle } from "./api";

const uuid = idSchema;
const intentSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("review"), other: uuid, revision: uuid }),
  z.object({
    kind: z.literal("settle"),
    other: uuid,
    settle: z.enum(["sent", "received"]),
    lineIds: z.array(uuid).min(1).max(500),
    note: z.string().max(4000).optional(),
  }),
  z.object({
    kind: z.literal("reject"),
    other: uuid,
    settleId: uuid,
    note: z.string().max(4000).optional(),
  }),
  z.object({ kind: z.literal("accept"), other: uuid, settleId: uuid }),
]);

/** Reviewing a balance change, settling chosen receipts, and rejecting or accepting a settle, with retry-key safety. */
export function useSettlementActions() {
  const user = useUser();
  const queryClient = useQueryClient();
  return useRetryableMutation({
    storageKey: `p2picks:settlement-action:${user.id}`,
    intentSchema,
    refresh: () => queryClient.invalidateQueries({ queryKey: keys.settlements(user.id) }),
    checkDescription: "the ledger",
    execute: async (intent, key) => {
      if (intent.kind === "review") {
        await acknowledgeReview(intent.other, intent.revision, key);
        return;
      }
      if (intent.kind === "settle") {
        await createSettle(intent.other, intent.settle, intent.lineIds, intent.note, key);
        return intent.settle === "sent"
          ? "Settled, unless they reject it within 48 hours."
          : "Marked as settled.";
      }
      if (intent.kind === "accept") {
        await acceptSettle(intent.settleId, key);
        return "Accepted. It's final now.";
      }
      await rejectSettle(intent.settleId, intent.note, key);
      return "Rejected. Those receipts are open again.";
    },
  });
}

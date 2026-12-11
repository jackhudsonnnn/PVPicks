import { z } from "zod";
import { idSchema } from "@/lib/api-client";
import { useRetryableMutation } from "@/lib/mutation";
import { acknowledgeReview, createSettle, rejectSettle } from "./api";

const uuid = idSchema;
const intentSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("review"), other: uuid, revision: uuid }),
  z.object({
    kind: z.literal("settle"),
    other: uuid,
    settle: z.enum(["sent", "received"]),
    lineIds: z.array(uuid).min(1).max(500),
  }),
  z.object({ kind: z.literal("reject"), other: uuid, settleId: uuid }),
]);

/** Reviewing a balance change, settling chosen receipts, and rejecting a settle, with retry-key safety. */
export function useSettlementActions(
  userId: string,
  refresh: () => Promise<void>,
  expire: () => void,
) {
  return useRetryableMutation({
    storageKey: `p2picks:settlement-action:${userId}`,
    intentSchema,
    refresh,
    expire,
    checkDescription: "the ledger",
    execute: async (intent, key) => {
      if (intent.kind === "review") {
        await acknowledgeReview(intent.other, intent.revision, key);
        return;
      }
      if (intent.kind === "settle") {
        await createSettle(intent.other, intent.settle, intent.lineIds, key);
        return intent.settle === "sent"
          ? "Settled, unless they reject it within 48 hours."
          : "Marked as settled.";
      }
      await rejectSettle(intent.settleId, key);
      return "Rejected. Those receipts are open again.";
    },
  });
}

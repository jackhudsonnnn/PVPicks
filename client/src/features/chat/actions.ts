import { z } from "zod";
import { useUser } from "@/features/people";
import { idSchema } from "@/lib/api-client";
import { useRetryableMutation } from "@/lib/mutation";
import { createPoll, sendChatMessage, setReaction, setVote } from "./api";

const uuid = idSchema;
const intentSchema = z.discriminatedUnion("kind", [
  z.object({
    kind: z.literal("send"),
    tableId: uuid,
    message: z.discriminatedUnion("kind", [
      z.object({ kind: z.literal("text"), text: z.string().min(1).max(8000) }),
      z.object({ kind: z.literal("gif"), gifId: z.string().regex(/^g\d{1,2}$/) }),
    ]),
  }),
  z.object({
    kind: z.literal("poll"),
    tableId: uuid,
    question: z.string().min(1).max(800),
    options: z.array(z.string().min(1).max(320)).min(2).max(6),
  }),
  z.object({
    kind: z.literal("vote"),
    tableId: uuid,
    messageId: uuid,
    option: z.number().int().min(0).max(5).nullable(),
  }),
  z.object({
    kind: z.literal("react"),
    tableId: uuid,
    messageId: uuid,
    emoji: z.string().min(1).max(64).nullable(),
  }),
]);

type ChatIntent = z.infer<typeof intentSchema>;

/** Sending, polls and reacting, with the same retry-key safety as bets and receipts. */
export function useChatActions(refresh: (intent: ChatIntent) => Promise<void>) {
  const user = useUser();
  return useRetryableMutation({
    storageKey: `p2picks:chat-action:${user.id}`,
    intentSchema,
    refresh,
    checkDescription: "the chat",
    execute: async (intent, key) => {
      if (intent.kind === "send") await sendChatMessage(intent.tableId, intent.message, key);
      else if (intent.kind === "poll")
        await createPoll(
          intent.tableId,
          { question: intent.question, options: intent.options },
          key,
        );
      else if (intent.kind === "vote") await setVote(intent.messageId, intent.option, key);
      else await setReaction(intent.messageId, intent.emoji, key);
    },
  });
}

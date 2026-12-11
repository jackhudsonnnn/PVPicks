import { z } from "zod";
import { useUser } from "@/features/people";
import { mutationRequest } from "@/lib/api-client";
import { useRetryableMutation } from "@/lib/mutation";

const intentSchema = z.object({
  kind: z.enum(["mode", "perk", "gif", "bug", "other"]),
  text: z.string().min(1).max(4000),
  link: z.string().max(4000).optional(),
});

/** Sends Guide feedback to POST /feedback with retry-key safety. */
export function useFeedbackActions() {
  const user = useUser();
  return useRetryableMutation({
    storageKey: `p2picks:feedback-action:${user.id}`,
    intentSchema,
    refresh: () => {},
    checkDescription: "nothing: feedback can't be listed yet, so retrying is the safe choice",
    execute: async (intent, key) => {
      await mutationRequest("/feedback", "POST", key, intent);
      // The form shows its own thank-you, so no toast.
    },
  });
}

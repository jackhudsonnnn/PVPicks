import { useQueryClient } from "@tanstack/react-query";
import { z } from "zod";
import { useUser } from "@/features/people";
import { sessionKey, userKey } from "@/lib/query-keys";
import { useRetryableMutation } from "@/lib/mutation";
import { putDebtCap, putInvitePreferences, updateProfile } from "./api";

const mode = z.enum(["open", "request", "closed"]);
const intentSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("invites"), friends: mode, following: mode }),
  z.object({
    kind: z.literal("debt-cap"),
    capCents: z.number().int().min(0).max(2147483600).multipleOf(100).nullable(),
  }),
  z.object({
    kind: z.literal("profile"),
    username: z.string().min(1).max(64).optional(),
    hue: z.number().int().min(1).max(5).optional(),
  }),
]);

/** Invite preferences, points limit and profile changes, with retry-key safety. */
export function usePreferencesActions() {
  const user = useUser();
  const queryClient = useQueryClient();
  return useRetryableMutation({
    storageKey: `p2picks:preferences-action:${user.id}`,
    intentSchema,
    // A profile change shows everywhere your name does, and in the session.
    refresh: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: userKey(user.id) }),
        queryClient.invalidateQueries({ queryKey: sessionKey }),
      ]),
    checkDescription: "your preferences",
    execute: async (intent, key) => {
      switch (intent.kind) {
        case "invites":
          await putInvitePreferences({ friends: intent.friends, following: intent.following }, key);
          return "Saved. Pending invitations that no longer qualify were cancelled.";
        case "debt-cap":
          await putDebtCap(intent.capCents, key);
          return intent.capCents === null ? "Points limit turned off." : "Points limit saved.";
        case "profile":
          await updateProfile(
            {
              ...(intent.username === undefined ? {} : { username: intent.username }),
              ...(intent.hue === undefined ? {} : { hue: intent.hue }),
            },
            key,
          );
          return intent.username === undefined
            ? "Color saved."
            : "Username saved. Use it the next time you sign in.";
      }
    },
  });
}

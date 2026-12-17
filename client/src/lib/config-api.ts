import { z } from "zod";
import { read, request } from "@/lib/api-client";
import type { AllParse, ParsesSpec, Spec, SpecResponse } from "@/lib/api-spec";

/**
 * Which of the app's three settings the backend runs as (`GET /config`): `dev` (local development, with the demo
 * picker), `lan` (the LAN watch party: sign-in codes and the party table) or `prod` (not configured yet). Code that
 * behaves the same everywhere never asks.
 */
export type AppMode = "dev" | "lan" | "prod";

const textRule = z.object({
  min: z.number().int().min(0),
  max: z.number().int().min(1),
  tooShort: z.string(),
  tooLong: z.string(),
  pattern: z.string().nullable(),
  badPattern: z.string().nullable(),
  /** The line a form shows under the field, when the server has one. */
  hint: z.string().nullable(),
});
const optionsRule = z.object({
  count: z.object({
    min: z.number().int().min(0),
    max: z.number().int().min(1),
    tooFew: z.string(),
    tooMany: z.string(),
  }),
  each: textRule,
  duplicate: z.string(),
  reserved: z.array(z.string()),
  reservedMessage: z.string().nullable(),
});
const formRules = z.object({
  chatMessage: textRule,
  feedbackLink: textRule,
  feedbackText: textRule,
  password: textRule,
  pollOptions: optionsRule,
  pollQuestion: textRule,
  reportNote: textRule,
  reportNoteOther: textRule,
  settleNote: textRule,
  tableName: textRule,
  u2pickOptions: optionsRule,
  u2pickQuestion: textRule,
  username: textRule,
});
const configSchema = z.object({
  mode: z.enum(["dev", "lan", "prod"]),
  googleSignIn: z.boolean(),
  forms: formRules,
});

/** A text field's limits and the server's sentence for each problem (see `form-rules.ts`). */
export type TextRule = z.infer<typeof textRule>;
/** A list of answers: how many, each one's rule, no duplicates, no reserved answers. */
export type OptionsRule = z.infer<typeof optionsRule>;
/** Every form's rules, by field. */
export type FormRules = z.infer<typeof formRules>;
export type Config = z.infer<typeof configSchema>;

export type ConfigChecks = AllParse<
  [
    ParsesSpec<Spec["FormRules"], typeof formRules>,
    ParsesSpec<SpecResponse<"getAppMode">, typeof configSchema>,
  ]
>;

export async function getConfig(signal?: AbortSignal): Promise<Config> {
  return read(await request("/config", signal ? { signal } : undefined), configSchema);
}

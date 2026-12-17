import type { FormRules, TextRule } from "@/lib/config-api";

const text = (min: number, max: number, tooShort: string, tooLong: string): TextRule => ({
  min,
  max,
  tooShort,
  tooLong,
  pattern: null,
  badPattern: null,
  hint: null,
});

/** What `GET /config` sends (the backend's `*Forms` classes), for tests that render forms. */
export const testFormRules: FormRules = {
  chatMessage: text(
    1,
    2000,
    "Write a message first.",
    "Keep messages to 2000 characters or fewer.",
  ),
  feedbackLink: {
    ...text(0, 4000, "", "That link is too long."),
    pattern: "https?://\\S+",
    badPattern: "Links start with http:// or https://",
  },
  feedbackText: text(10, 1000, "Write at least 10 characters.", "Keep it under 1000 characters."),
  password: text(12, 64, "Use at least 12 characters.", "Use at most 64 characters."),
  pollOptions: {
    count: {
      min: 2,
      max: 6,
      tooFew: "Add at least two options.",
      tooMany: "A poll has at most 6 options.",
    },
    each: text(1, 80, "Fill in each option.", "Keep each option to 80 characters or fewer."),
    duplicate: "Each option has to be different.",
    reserved: [],
    reservedMessage: null,
  },
  pollQuestion: text(
    1,
    200,
    "Ask a question first.",
    "Keep the question to 200 characters or fewer.",
  ),
  reportNote: text(0, 500, "", "Keep it to 500 characters."),
  reportNoteOther: text(1, 500, "Tell us what happened.", "Keep it to 500 characters."),
  settleNote: {
    ...text(0, 300, "", "Keep notes to 300 characters."),
    hint: "Optional. Only the two of you see it, with this settle-up.",
  },
  tableName: text(1, 14, "Give the table a name.", "Keep the name to 14 characters or fewer."),
  u2pickOptions: {
    count: {
      min: 2,
      max: 6,
      tooFew: "Add at least two options.",
      tooMany: "Use 6 options or fewer.",
    },
    each: text(1, 40, "Fill in each option.", "Keep options to 40 characters or fewer."),
    duplicate: "Each option needs to be different.",
    reserved: ["no guess"],
    reservedMessage: '"No guess" means sitting out, so it can\'t be an option.',
  },
  u2pickQuestion: text(
    1,
    120,
    "Write what you're betting on.",
    "Keep the question to 120 characters or fewer.",
  ),
  username: {
    ...text(3, 15, "Use at least 3 characters.", "Use 15 characters or fewer."),
    pattern: "[a-z0-9_]+",
    badPattern: "Use only letters, numbers and underscores.",
    hint: "3–15 lowercase letters, numbers or underscores.",
  },
};

/** A `GET /config` answer for tests that mock `getConfig`. */
export const testConfig = (mode: "dev" | "lan" | "prod", googleSignIn = false) => ({
  mode,
  googleSignIn,
  forms: testFormRules,
});

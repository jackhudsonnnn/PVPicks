import type { SettlerRule } from "./types";

/** U2Pick, the custom mode where the proposer writes the question and options. Their limits are the server's. */

export const SETTLER_RULES: { id: SettlerRule; label: string; description: string }[] = [
  { id: "anyone", label: "Anyone", description: "Anyone at the table can call it." },
  {
    id: "non_participants",
    label: "Non-participants",
    description:
      "Only people at the table who aren't in the pot. If everyone's in, the host calls it.",
  },
  { id: "hosts", label: "Host", description: "The table's host calls it." },
  { id: "me", label: "Me", description: "Only the person who proposed it calls it." },
];

export const settlerRule = (id: SettlerRule) => SETTLER_RULES.find((r) => r.id === id)!;

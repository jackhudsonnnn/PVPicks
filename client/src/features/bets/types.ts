export type ModeId =
  | "u2pick"
  | "spreads"
  | "totals"
  | "player_props"
  | "king_of_the_hill"
  | "next_score"
  | "predict_drive"
  | "jackblack"
  | "holdem";

/** Who may call the outcome of a U2Pick (custom) bet. The server enforces it. */
export type SettlerRule = "anyone" | "non_participants" | "hosts" | "me";

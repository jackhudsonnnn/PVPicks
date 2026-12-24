/** What an admin did or saw, as `admin_audit_log` records it (the server's list; the API spec has the same). */
export const AUDIT_ACTIONS = [
  "view_user",
  "search_activity",
  "view_activity",
  "delete_player",
  "unfreeze",
  "clear_strikes",
  "strike_report",
  "dismiss_report",
  "view_bet_box",
  "export_bet_box",
  "view_signup_requests",
  "approve_signup",
  "decline_signup",
] as const;

export type AuditAction = (typeof AUDIT_ACTIONS)[number];

/** What the admin did, as a phrase that follows their name: "opened the audit", "searched “bet”". */
export function auditPhrase(entry: { action: AuditAction; query: string | null }): string {
  switch (entry.action) {
    case "view_user":
      return "opened the audit";
    case "search_activity":
      return `searched “${entry.query ?? ""}”`;
    case "view_activity":
      return entry.query ? `read their ${entry.query}s` : "read their activity";
    case "delete_player":
      return "deleted the account";
    case "unfreeze":
      return "unfroze the account";
    case "clear_strikes":
      return "cleared their strikes";
    case "strike_report":
      return "upheld a report";
    case "dismiss_report":
      return "dismissed a report";
    case "view_bet_box":
      return "read the bet entry log";
    case "export_bet_box":
      return `exported the bet entry log (${entry.query ?? ""})`;
    case "view_signup_requests":
      return "read the sign-up requests";
    case "approve_signup":
      return "let them in from a sign-up request";
    case "decline_signup":
      return entry.query
        ? `declined ${entry.query}’s sign-up request`
        : "declined a sign-up request";
  }
}

/** The same phrase as a card label: "Opened the audit". */
export function auditLabel(entry: { action: AuditAction; query: string | null }): string {
  const phrase = auditPhrase(entry);
  return phrase.charAt(0).toUpperCase() + phrase.slice(1);
}

/** What an admin did or saw, as `admin_audit_log` records it (the server's list; the API spec has the same). */
export const AUDIT_ACTIONS = [
  "view_user",
  "search_activity",
  "view_activity",
  "create_player",
  "reveal_code",
  "rotate_code",
  "delete_player",
  "clear_lockout",
  "unfreeze",
  "clear_strikes",
  "strike_report",
  "dismiss_report",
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
    case "create_player":
      return "created the account";
    case "reveal_code":
      return "showed the sign-in code";
    case "rotate_code":
      return "rotated the sign-in code";
    case "delete_player":
      return "deleted the account";
    case "clear_lockout":
      return "cleared a sign-in lockout";
    case "unfreeze":
      return "unfroze the account";
    case "clear_strikes":
      return "cleared their strikes";
    case "strike_report":
      return "upheld a report";
    case "dismiss_report":
      return "dismissed a report";
  }
}

/** The same phrase as a card label: "Opened the audit". */
export function auditLabel(entry: { action: AuditAction; query: string | null }): string {
  const phrase = auditPhrase(entry);
  return phrase.charAt(0).toUpperCase() + phrase.slice(1);
}

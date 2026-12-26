/**
 * Browser storage keys that aren't per-account. Account data lives on the server; retryable mutations key
 * their own entries per user (see `mutation.ts`).
 */
export const SHARED_KEYS = {
  /** Theme, felt color and motion stay with the device. */
  display: "p2picks.display",
  /** A friend or table link opened here and not answered yet; it waits through signing in. */
  openedLink: "p2picks.opened-link",
} as const;

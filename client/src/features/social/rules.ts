import type { SocialIntent } from "./actions";
import type { Relationships, TableInvite } from "./api";

/** Rules for people lists and search, matching the server. */

type PeopleTab = "followers" | "following" | "blocked";

/** Usernames are 1–15 lowercase letters, digits or underscores; search uses the same rule. */
export function searchTerm(text: string): string | null {
  const term = text.trim().toLowerCase();
  return /^[a-z0-9_]{1,15}$/.test(term) ? term : null;
}

export function peopleIn(tab: PeopleTab, relationships: Relationships): string[] {
  const { followingIds, followerIds, blockedIds } = relationships;
  switch (tab) {
    case "followers":
      return followerIds;
    case "following":
      return followingIds;
    case "blocked":
      return blockedIds;
  }
}

/**
 * Your people with the follows and blocks on their way to the server, which show at once; the server's answer replaces
 * them. New follows and blocks go first, as the server lists them. A block ends the follows both ways.
 */
export function withSentRelationships(
  people: Relationships,
  sending: readonly SocialIntent[],
): Relationships {
  return sending.reduce((shown, intent) => {
    if (intent.kind === "report") return shown;
    const id = intent.userId;
    const without = (ids: string[]) => ids.filter((other) => other !== id);
    const first = (ids: string[]) => (ids.includes(id) ? ids : [id, ...ids]);
    if (intent.kind === "block")
      return intent.block
        ? {
            followingIds: without(shown.followingIds),
            followerIds: without(shown.followerIds),
            friendIds: without(shown.friendIds),
            openFollowingIds: without(shown.openFollowingIds),
            blockedIds: first(shown.blockedIds),
          }
        : { ...shown, blockedIds: without(shown.blockedIds) };
    return intent.follow
      ? {
          ...shown,
          followingIds: first(shown.followingIds),
          friendIds: shown.followerIds.includes(id) ? first(shown.friendIds) : shown.friendIds,
        }
      : {
          ...shown,
          followingIds: without(shown.followingIds),
          friendIds: without(shown.friendIds),
          openFollowingIds: without(shown.openFollowingIds),
        };
  }, people);
}

/** The table requests still to answer: one you just answered leaves at once, and comes back if that's refused. */
export function unanswered(
  invites: TableInvite[],
  sending: readonly { inviteId: string }[] = [],
): TableInvite[] {
  return invites.filter((invite) => !sending.some((intent) => intent.inviteId === invite.id));
}

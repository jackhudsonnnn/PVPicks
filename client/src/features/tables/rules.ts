import type { Relationships } from "@/features/social";

/**
 * The people a host can try to add, newest follow first: everyone who follows them, then people they follow who
 * let hosts who follow them add them (`openFollowingIds`, from the server), leaving out members and blocks. Their
 * own settings still decide on the server whether each one joins, gets a request or isn't added.
 */
export function addablePeople(relationships: Relationships, memberIds: string[] = []): string[] {
  const seen = new Set([...memberIds, ...relationships.blockedIds]);
  return [...relationships.followerIds, ...relationships.openFollowingIds].filter((id) => {
    if (seen.has(id)) return false;
    seen.add(id);
    return true;
  });
}

/** How someone in that list is related to you, for their card: a friend, a follower, or someone you follow. */
export function addableStatus(
  relationships: Relationships,
  id: string,
): "friend" | "follower" | "following" {
  if (relationships.friendIds.includes(id)) return "friend";
  return relationships.followerIds.includes(id) ? "follower" : "following";
}

/**
 * Whole points typed into a field ("1,000" too), in cents, or null when it isn't a whole number. The server checks
 * the range and words the refusal.
 */
export function wholePointsCents(text: string): number | null {
  const trimmed = text.trim().replace(/,/g, "");
  if (!/^\d{1,9}$/.test(trimmed)) return null;
  return Number(trimmed) * 100;
}

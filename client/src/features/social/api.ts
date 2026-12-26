import { z } from "zod";
import type { AllParse, ParsesSpec, Spec, SpecResponse } from "@/lib/api-spec";
import {
  BackendError,
  mutationRequest,
  read,
  request,
  write,
  idSchema,
  idSegment,
} from "@/lib/api-client";
import { userSchema, type User } from "@/features/people";

const uuid = idSchema;
/** Each list newest first: following and followers by follow time, friends by when the second follow happened. */
const relationshipsSchema = z.object({
  followingIds: z.array(uuid),
  followerIds: z.array(uuid),
  friendIds: z.array(uuid),
  blockedIds: z.array(uuid),
  openFollowingIds: z.array(uuid),
});
const inviteSchema = z.object({
  id: uuid,
  tableId: uuid,
  tableName: z.string(),
  tableEmoji: z.string(),
  fromId: uuid,
  userId: uuid,
  createdAt: z.string().datetime({ offset: true }),
  /** Up to four members whose profiles you can read, in join order, for the request's avatars. */
  memberPreview: z.array(uuid).max(4),
  /** Everyone at the table, including members the preview leaves out. */
  memberCount: z.number().int().min(1),
});

/** A new friend or table link's token, and when it stops working. */
const shareLinkTokenSchema = z.object({
  token: uuid,
  expiresAt: z.string().datetime({ offset: true }),
});
/** What an opened link does: joins `table`, or makes you friends with `fromId` when it's null. */
const shareLinkSchema = z.object({
  fromId: uuid,
  table: z
    .object({
      id: uuid,
      name: z.string(),
      emoji: z.string(),
      memberPreview: z.array(uuid).max(4),
      memberCount: z.number().int().min(1),
    })
    .nullable(),
  /** You're already friends, or already at the table. */
  done: z.boolean(),
});
export type ShareLink = z.infer<typeof shareLinkSchema>;

/** An id as a URL path segment (a malformed id is a 404 before any request). */
const personSegment = (id: string) => idSegment(id, "Person not found.");

export type Relationships = z.infer<typeof relationshipsSchema>;
export type TableInvite = z.infer<typeof inviteSchema>;

export async function getRelationships(signal?: AbortSignal): Promise<Relationships> {
  return read(
    await request("/me/relationships", signal ? { signal } : undefined),
    relationshipsSchema,
  );
}

/** Username search, excluding you, deleted users and blocks in either direction; 50 per page. */
export async function searchUsers(
  query: string,
  cursor: string | null,
  signal?: AbortSignal,
): Promise<{ items: User[]; nextCursor: string | null }> {
  const params = new URLSearchParams({ query });
  if (cursor) params.set("cursor", cursor);
  return read(
    await request(`/users?${params}`, signal ? { signal } : undefined),
    z.object({ items: z.array(userSchema), nextCursor: z.string().nullable() }),
  );
}

export async function setFollow(userId: string, follow: boolean, key: string) {
  await mutationRequest(`/follows/${personSegment(userId)}`, follow ? "POST" : "DELETE", key);
}

/** How many current tables you share with someone (the block confirm says what a block does there). */
const sharedTablesSchema = z.object({ count: z.number().int().min(0) });

/** `tsc` fails here when the spec and these schemas drift apart (`npm run gen:api` after a spec change). */
export type SocialParseSpec = AllParse<
  [
    ParsesSpec<SpecResponse<"getSharedTables">, typeof sharedTablesSchema>,
    ParsesSpec<Spec["ShareLinkToken"], typeof shareLinkTokenSchema>,
    ParsesSpec<Spec["ShareLink"], typeof shareLinkSchema>,
  ]
>;

export async function getSharedTables(userId: string, signal?: AbortSignal): Promise<number> {
  const shared = await read(
    await request(`/me/shared-tables/${personSegment(userId)}`, signal ? { signal } : undefined),
    sharedTablesSchema,
  );
  return shared.count;
}

export async function setBlock(userId: string, block: boolean, key: string) {
  await mutationRequest(`/blocks/${personSegment(userId)}`, block ? "POST" : "DELETE", key);
}

export async function listInvites(signal?: AbortSignal): Promise<TableInvite[]> {
  return read(
    await request("/me/invites", signal ? { signal } : undefined),
    z.array(inviteSchema).max(100),
  );
}

export async function respondToInvite(inviteId: string, accept: boolean, key: string) {
  if (!uuid.safeParse(inviteId).success) throw new BackendError("Invitation not found.", 404);
  await mutationRequest(`/invites/${encodeURIComponent(inviteId)}/respond`, "POST", key, {
    accept,
  });
}

/** Makes a link one person can accept: to join `tableId` (its host only), or to be your friend without one. */
export async function createShareLink(tableId?: string) {
  const path = tableId
    ? `/tables/${idSegment(tableId, "Table not found.")}/invite-links`
    : "/me/friend-links";
  return read(await write(path, "POST"), shareLinkTokenSchema);
}

const linkSegment = (token: string) =>
  idSegment(token, "This link isn't complete. Copy it again, or ask for a new one.");

export async function openShareLink(token: string, signal?: AbortSignal): Promise<ShareLink> {
  return read(
    await request(`/share-links/${linkSegment(token)}`, signal ? { signal } : undefined),
    shareLinkSchema,
  );
}

/** Safe to send again: the server answers the same once you're friends or at the table. */
export async function acceptShareLink(token: string) {
  await write(`/share-links/${linkSegment(token)}/accept`, "POST");
}

export type ReportReason = "harassment" | "settlement" | "spam" | "offensive" | "other";

export interface Report {
  targetId: string;
  reason: ReportReason;
  note: string;
  tableId?: string | undefined;
  messageId?: string | undefined;
  /** A bet they proposed at that table (its question and choices go with the report). */
  betId?: string | undefined;
}

/** Files a private report for moderators; a message's content is kept with it. */
export async function submitReport(report: Report, key: string) {
  // Optional context is left out rather than sent as null.
  const body = Object.fromEntries(
    Object.entries(report).filter(([, value]) => value !== undefined),
  );
  await mutationRequest("/reports", "POST", key, body);
}

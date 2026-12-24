import { z } from "zod";
import type { ParsesSpec, Spec } from "@/lib/api-spec";
import { idSchema, mutationRequest, read, request, write, idSegment } from "@/lib/api-client";

const person = z.object({
  id: idSchema,
  username: z.string().nullable(),
  hue: z.number().int().min(1).max(5).nullable(),
  status: z.enum(["ACTIVE", "FROZEN", "DELETED"]),
  strikes: z.number().int().min(0).max(3),
});
const reportSchema = z.object({
  id: idSchema,
  reason: z.enum(["harassment", "settlement", "spam", "offensive", "other"]),
  note: z.string(),
  status: z.enum(["OPEN", "RESOLVED", "DISMISSED"]),
  createdAt: z.string().datetime({ offset: true }),
  reporter: person,
  target: person,
  tableId: idSchema.nullable().optional(),
  tableName: z.string().nullable().optional(),
  messageSnapshot: z.string().nullable().optional(),
});

export type ModerationPerson = z.infer<typeof person>;
export type ModerationReport = z.infer<typeof reportSchema>;

/** A page of an admin list (50 at most); pass `nextCursor` back for the next one. */
export interface AdminPage<T> {
  items: T[];
  nextCursor: string | null;
}

export const page = <T extends z.ZodTypeAny>(item: T) =>
  z.object({ items: z.array(item).max(50), nextCursor: z.string().min(1).nullable() });

export const withCursor = (path: string, cursor: string | null) =>
  cursor === null
    ? path
    : `${path}${path.includes("?") ? "&" : "?"}cursor=${encodeURIComponent(cursor)}`;

/** The moderation queue, newest first, 50 at a time. */
export async function listReports(
  all: boolean,
  cursor: string | null,
  signal?: AbortSignal,
): Promise<AdminPage<ModerationReport>> {
  return read(
    await request(
      withCursor(`/admin/reports?status=${all ? "all" : "open"}`, cursor),
      signal ? { signal } : undefined,
    ),
    page(reportSchema),
  );
}

/** Frozen first, then most strikes, then by name, 50 at a time. */
/** Players with strikes or a frozen account; `search` keeps usernames starting with it. */
export async function listFlagged(
  cursor: string | null,
  signal?: AbortSignal,
  search = "",
): Promise<AdminPage<ModerationPerson>> {
  const path = search.trim()
    ? `/admin/users/flagged?q=${encodeURIComponent(search.trim())}`
    : "/admin/users/flagged";
  return read(
    await request(withCursor(path, cursor), signal ? { signal } : undefined),
    page(person),
  );
}

/**
 * Admin actions. Each is one-shot on the server (a second strike or dismissal of the same report answers
 * "already handled"), so a fresh key per attempt is safe and there's no saved retry.
 */
export async function moderate(
  action: "dismiss" | "strike",
  reportId: string,
): Promise<{ strikes: number; frozen: boolean } | null> {
  const response = await mutationRequest(
    `/admin/reports/${idSegment(reportId, "Report not found.")}/${action}`,
    "POST",
    crypto.randomUUID(),
  );
  if (action === "dismiss" || response.status === 204) return null;
  return read(response, z.object({ strikes: z.number().int(), frozen: z.boolean() }));
}

export async function changeUser(action: "unfreeze" | "clear-strikes", userId: string) {
  await mutationRequest(
    `/admin/users/${idSegment(userId, "Player not found.")}/${action}`,
    "POST",
    crypto.randomUUID(),
  );
}

const playerSchema = z.object({
  id: idSchema,
  username: z.string(),
  hue: z.number().int().min(1).max(5),
  status: z.enum(["ACTIVE", "FROZEN"]),
  lastSignInAt: z.string().datetime({ offset: true }).nullable(),
  createdAt: z.string().datetime({ offset: true }),
  strikes: z.number().int().min(0).max(3),
  openReports: z.number().int().min(0),
});

export type AdminPlayer = z.infer<typeof playerSchema>;

/** Players, newest first, 50 at a time; `search` keeps usernames starting with it. */
export async function listPlayers(
  cursor: string | null,
  signal?: AbortSignal,
  search = "",
): Promise<AdminPage<AdminPlayer>> {
  const path = search.trim()
    ? `/admin/players?q=${encodeURIComponent(search.trim().toLowerCase())}`
    : "/admin/players";
  return read(
    await request(withCursor(path, cursor), signal ? { signal } : undefined),
    page(playerSchema),
  );
}

function post(path: string, body?: object, method: "POST" | "DELETE" = "POST") {
  return write(path, method, body === undefined ? {} : { body });
}

/**
 * Deletes a player outright, square or not: their open bets wash for everyone at those tables. Returns how many
 * washed.
 */
export async function deletePlayer(playerId: string): Promise<number> {
  return (
    await read(
      await post(`/admin/players/${encodeURIComponent(playerId)}`, undefined, "DELETE"),
      z.object({ washedBets: z.number().int().min(0) }),
    )
  ).washedBets;
}

const signupRequestSchema = z.object({
  id: idSchema,
  username: z.string(),
  email: z.string().nullable(),
  createdAt: z.string().datetime({ offset: true }),
  expiresAt: z.string().datetime({ offset: true }),
});

export type SignupRequest = z.infer<typeof signupRequestSchema>;
export type SignupRequestChecks = ParsesSpec<Spec["SignupRequest"], typeof signupRequestSchema>;

/** Sign-up requests waiting for the admin, oldest first, 50 at a time. */
export async function listSignupRequests(
  cursor: string | null,
  signal?: AbortSignal,
): Promise<AdminPage<SignupRequest>> {
  return read(
    await request(withCursor("/admin/signup-requests", cursor), signal ? { signal } : undefined),
    page(signupRequestSchema),
  );
}

const GONE = "That request isn't here anymore.";

/** Lets the person in: the server creates their account with the username they asked for. */
export async function approveSignupRequest(id: string): Promise<{ username: string }> {
  return read(
    await write(`/admin/signup-requests/${idSegment(id, GONE)}/approve`, "POST", {}),
    z.object({ accountId: idSchema, username: z.string() }),
  );
}

/** Declines (deletes) the request; they may ask again. */
export async function declineSignupRequest(id: string): Promise<void> {
  await write(`/admin/signup-requests/${idSegment(id, GONE)}`, "DELETE", {});
}

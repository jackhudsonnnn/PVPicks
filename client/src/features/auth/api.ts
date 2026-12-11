import { z } from "zod";
import { BackendError, forgetCsrf, read, request, isUnauthorized, write } from "@/lib/api-client";
import { userSchema } from "@/features/people";

const currentUserSchema = userSchema.extend({ role: z.enum(["PLAYER", "ADMIN"]) });

/** The signed-in account; admins get the admin view because they cannot use player APIs. */
type CurrentUser = z.infer<typeof currentUserSchema>;

export async function currentUser(signal?: AbortSignal): Promise<CurrentUser | null> {
  try {
    return await read(await request("/me", signal ? { signal } : undefined), currentUserSchema);
  } catch (error) {
    if (isUnauthorized(error)) return null;
    throw error;
  }
}

/** Admin sign-in with username and password (players sign in with a code). */
export async function signIn(username: string, password: string): Promise<CurrentUser> {
  await write("/auth/login", "POST", { body: { username, password } });
  return signedIn();
}

/** Signs a player in with their code (typed, or from their QR link); case, spaces and dashes don't matter. */
/**
 * Signs a player in with their code: typed with their `username`, or from a QR link with their `player` id (stable
 * across renames).
 */
export async function signInWithCode(
  who: { username: string } | { player: string },
  code: string,
): Promise<CurrentUser> {
  await write("/auth/code", "POST", { body: { ...who, code } });
  return signedIn();
}

/** Changes your own password (admins only; players have none); your other sessions end. */
export async function changePassword(currentPassword: string, newPassword: string): Promise<void> {
  await write("/auth/password", "POST", { body: { currentPassword, newPassword } });
  forgetCsrf();
}

export async function signOut(): Promise<void> {
  await write("/auth/logout", "POST");
  forgetCsrf();
}

const demoAccountSchema = userSchema.extend({
  role: z.enum(["PLAYER", "ADMIN"]),
  frozen: z.boolean(),
});
const demoAccountsSchema = z.object({
  main: z.array(demoAccountSchema),
  others: z.array(demoAccountSchema),
});

export type DemoAccount = z.infer<typeof demoAccountSchema>;
export type DemoAccounts = z.infer<typeof demoAccountsSchema>;

/**
 * The demo's sign-in picker: the main accounts, then demo users whose username starts with `query`. Null when the
 * backend has no demo (404), so the password form shows instead.
 */
export async function demoAccounts(
  query: string,
  signal?: AbortSignal,
): Promise<DemoAccounts | null> {
  try {
    const path = `/dev/demo/accounts?q=${encodeURIComponent(query)}`;
    return await read(await request(path, signal ? { signal } : undefined), demoAccountsSchema);
  } catch (error) {
    if (error instanceof BackendError && error.status === 404) return null;
    throw error;
  }
}

/** Signs in as a demo account without a password (dev demo only). */
export async function signInAs(userId: string): Promise<CurrentUser> {
  await write("/dev/demo/sign-in", "POST", { body: { userId } });
  return signedIn();
}

/**
 * The account a sign-in just started. The sign-in rotated the CSRF cookie, so the kept token is dropped. Null here
 * means the new session cookie didn't stick (a blocked cookie), which only a fresh sign-in can fix.
 */
async function signedIn(): Promise<CurrentUser> {
  forgetCsrf();
  const user = await currentUser();
  if (!user)
    throw new BackendError("The session could not be verified. Please try signing in again.");
  return user;
}

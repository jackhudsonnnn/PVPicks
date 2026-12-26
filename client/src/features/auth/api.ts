import { z } from "zod";
import { BackendError, forgetCsrf, read, request, isUnauthorized, write } from "@/lib/api-client";
import { userSchema } from "@/features/people";
import type { AllParse, ParsesSpec, SpecResponse } from "@/lib/api-spec";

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

export async function signOut(): Promise<void> {
  await write("/auth/logout", "POST");
  forgetCsrf();
}

/** Signs in as a demo account without a password, or as the demo admin without an id (dev demo only). */
export async function signInAs(userId?: string): Promise<CurrentUser> {
  await write("/dev/demo/sign-in", "POST", userId ? { body: { userId } } : {});
  return signedIn();
}

/**
 * Where Continue with Google goes: the backend sends the browser to Google, and Google sends it back to the app's
 * `/welcome`, which finishes the sign-in. A full page load, not a request.
 */
export const GOOGLE_SIGN_IN_PATH = "/api/auth/oauth2/google";

export function continueWithGoogle() {
  window.location.assign(GOOGLE_SIGN_IN_PATH);
}

const pendingSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("signIn") }),
  z.object({
    kind: z.literal("signUp"),
    email: z.string().optional(),
    suggestedUsername: z.string(),
    admin: z.boolean(),
  }),
  z.object({ kind: z.literal("failed"), message: z.string() }),
]);

/**
 * What's waiting after Google: a returning account to sign in, a new account to name, or why sign-in failed (shown
 * once).
 */
export type PendingGoogleSignIn = z.infer<typeof pendingSchema>;

export type AuthChecks = AllParse<
  [ParsesSpec<SpecResponse<"getPendingGoogleSignIn">, typeof pendingSchema>]
>;

/** `GET /auth/google/pending`: throws the server's 404 when nothing is waiting. */
export async function pendingGoogleSignIn(signal?: AbortSignal): Promise<PendingGoogleSignIn> {
  return read(
    await request("/auth/google/pending", signal ? { signal } : undefined),
    pendingSchema,
  );
}

/**
 * Finishes a returning account's Google sign-in. It's a request from the app, so it carries the earlier session
 * cookie, which the server ends.
 */
export async function signInWithGoogle(): Promise<CurrentUser> {
  await write("/auth/google/sign-in", "POST");
  return signedIn();
}

/** What a first Google sign-in's username led to: an admin's account, signed in, or a request for the admin. */
export type GoogleSignUp =
  { kind: "signedIn"; user: CurrentUser } | { kind: "requested"; message: string };

/**
 * Sends the username once the person agreed to the terms. Joining needs the admin's approval, so for anyone but an
 * admin the server files a request (202, with what to do next) and signs nobody in. `linkToken` is the friend or
 * table link they opened first, whose days start again once they're let in.
 */
export async function signUpWithGoogle(
  username: string,
  agreed: boolean,
  linkToken: string | null,
): Promise<GoogleSignUp> {
  const response = await write("/auth/google/sign-up", "POST", {
    body: { username, agreed, ...(linkToken ? { linkToken } : {}) },
  });
  if (response.status === 202) {
    const { message } = await read(response, z.object({ message: z.string() }));
    return { kind: "requested", message };
  }
  return { kind: "signedIn", user: await signedIn() };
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

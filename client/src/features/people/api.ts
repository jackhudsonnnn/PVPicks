import { z } from "zod";
import { BackendError, idSchema, read, request } from "@/lib/api-client";

export const userSchema = z.object({
  id: z.guid(),
  username: z.string(),
  hue: z.number().int().min(1).max(5),
});

const profileSchema = z.union([
  userSchema,
  z.object({
    id: z.guid(),
    displayName: z.literal("Deleted user"),
    deleted: z.literal(true),
  }),
]);

export type User = z.infer<typeof userSchema>;
type UserProfile = z.infer<typeof profileSchema>;

/** Most ids one `GET /profiles` takes (UserLookupController.MAX_IDS). */
const BATCH = 50;
type Waiter = { resolve: (profile: UserProfile) => void; reject: (error: unknown) => void };
const queued = new Map<string, Waiter[]>();
let flushScheduled = false;

/**
 * One person's profile. Lookups asked for in the same tick go out together: a screen of 50 people is one
 * `GET /profiles` instead of 50 requests (docs/site/performance.md). A lone lookup (one profile changed) uses
 * `GET /users/{id}`. People the server doesn't show you reject with 404, as one at a time.
 */
export function getProfile(id: string, signal?: AbortSignal): Promise<UserProfile> {
  if (!idSchema.safeParse(id).success)
    return Promise.reject(new BackendError("Profile not found.", 404));
  return new Promise((resolve, reject) => {
    const waiter = { resolve, reject };
    queued.set(id, [...(queued.get(id) ?? []), waiter]);
    signal?.addEventListener(
      "abort",
      () => {
        const left = (queued.get(id) ?? []).filter((other) => other !== waiter);
        if (left.length) queued.set(id, left);
        else queued.delete(id);
        reject(signal.reason);
      },
      { once: true },
    );
    if (!flushScheduled) {
      flushScheduled = true;
      setTimeout(flushProfiles, 0);
    }
  });
}

function flushProfiles() {
  flushScheduled = false;
  const batch = new Map(queued);
  queued.clear();
  const ids = [...batch.keys()];
  for (let start = 0; start < ids.length; start += BATCH) {
    const chunk = ids.slice(start, start + BATCH);
    void loadProfiles(chunk).then(
      (found) => {
        for (const id of chunk) {
          const profile = found.get(id);
          for (const waiter of batch.get(id) ?? []) {
            if (profile) waiter.resolve(profile);
            else waiter.reject(new BackendError("Profile not found.", 404));
          }
        }
      },
      (error: unknown) =>
        chunk.forEach((id) => batch.get(id)?.forEach((waiter) => waiter.reject(error))),
    );
  }
}

async function loadProfiles(ids: string[]): Promise<Map<string, UserProfile>> {
  if (ids.length === 1) {
    const id = ids[0]!;
    try {
      const profile = await read(await request(`/users/${encodeURIComponent(id)}`), profileSchema);
      if (profile.id !== id) throw new BackendError("The backend returned an unexpected response.");
      return new Map([[id, profile]]);
    } catch (error) {
      if (error instanceof BackendError && error.status === 404) return new Map();
      throw error;
    }
  }
  const page = await read(
    await request(`/profiles?ids=${ids.map(encodeURIComponent).join(",")}`),
    z.object({ items: z.array(profileSchema).max(BATCH) }),
  );
  const asked = new Set(ids);
  const found = new Map<string, UserProfile>();
  for (const profile of page.items) {
    if (!asked.has(profile.id))
      throw new BackendError("The backend returned an unexpected response.");
    found.set(profile.id, profile);
  }
  return found;
}

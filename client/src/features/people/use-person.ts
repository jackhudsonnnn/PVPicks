import { useQuery } from "@tanstack/react-query";
import type { Hue } from "@/features/preferences";
import { keys } from "@/lib/query-keys";
import { getProfile } from "./api";
import { useUser } from "./session";

export interface Person {
  name: string;
  hue: Hue | null;
  deleted: boolean;
}

/**
 * One person's profile, cached once per session for every name and avatar that shows them. Live profile.changed
 * events invalidate it (`PersonalUpdates`), so it never refetches on its own. Not for the viewer, who is "You".
 */
export function useProfile(id: string) {
  const user = useUser();
  return useQuery({
    queryKey: keys.profile(user.id, id),
    queryFn: ({ signal }) => getProfile(id, signal),
    staleTime: Infinity,
    enabled: id !== user.id,
  });
}

/** A person's display name and color; the viewer is always "You". */
export function usePerson(id: string): Person | null {
  const user = useUser();
  const query = useProfile(id);
  // The schema limits hues to 1-5.
  if (id === user.id) return { name: "You", hue: user.hue as Hue, deleted: false };
  if (!query.data) return null;
  return "username" in query.data
    ? { name: query.data.username, hue: query.data.hue as Hue, deleted: false }
    : { name: query.data.displayName, hue: null, deleted: true };
}

/**
 * A friend or table link on its way in. `/invite/<token>` only keeps the token in this browser and goes Home, so the
 * link survives signing in with Google, and the admin's approval for someone new. Once someone signed in has been
 * shown it, the browser forgets it, so it's never left for the next person to sign in here.
 */
import { useCallback, useState } from "react";
import { z } from "zod";
import { readJson, writeJson } from "@/lib/storage";
import { SHARED_KEYS } from "@/lib/storage-keys";

const PATH = /^\/invite\/([^/]+)\/?$/;

/** The token in a link's path, or null on any other page. */
export const linkTokenIn = (pathname: string) => PATH.exec(pathname)?.[1] ?? null;

/** Forgets the saved link; one on screen stays until it's answered. */
export const forgetSavedLink = () => void writeJson(SHARED_KEYS.openedLink, null);

/** The link opened in this browser and not answered yet. */
export function useOpenedLink() {
  const [token, setToken] = useState(() =>
    readJson(SHARED_KEYS.openedLink, z.string().max(100).nullable(), null),
  );
  const keep = useCallback((next: string | null) => {
    writeJson(SHARED_KEYS.openedLink, next);
    setToken(next);
  }, []);
  return [token, keep] as const;
}

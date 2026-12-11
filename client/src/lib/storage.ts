import { z } from "zod";

/**
 * Safe browser storage. Every call is a no-op (or returns the fallback) during SSR,
 * in private modes that block storage, or when saved data is missing or broken,
 * so a bad value can never crash the app. Keys live in `lib/storage-keys.ts`.
 */

function store(): Storage | null {
  try {
    return typeof window === "undefined" ? null : window.localStorage;
  } catch {
    return null;
  }
}

/**
 * Reads a saved JSON value held to `schema`, since anything could be in storage; a missing, unreadable or
 * mis-shaped value gives the fallback.
 */
export function readJson<T>(key: string, schema: z.ZodType<T>, fallback: T): T {
  try {
    const raw = store()?.getItem(key);
    if (raw == null) return fallback;
    const parsed = schema.safeParse(JSON.parse(raw));
    return parsed.success ? parsed.data : fallback;
  } catch {
    return fallback;
  }
}

/** Saves a value as JSON. Returns false when storage is unavailable or full. */
export function writeJson(key: string, value: unknown): boolean {
  try {
    const s = store();
    if (!s) return false;
    s.setItem(key, JSON.stringify(value));
    return true;
  } catch {
    return false;
  }
}

export const isArray = (v: unknown): v is unknown[] => Array.isArray(v);
/** Any saved object, for values whose fields are checked one by one. */
export const recordSchema = z.record(z.string(), z.unknown());

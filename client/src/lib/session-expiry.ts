import { backendErrorMessage, isUnauthorized } from "./api-client";

type Listener = (message: string) => void;
const listeners = new Set<Listener>();

/**
 * Ends the signed-in session on this screen: the server no longer recognizes it (a 401 from any read or write, or
 * the session check after the live connection closed). The app listens (`onSessionExpired`) and returns to sign-in
 * with `message`, the server's own words when it sent some.
 */
export function expireSession(message: string) {
  listeners.forEach((listener) => listener(message));
}

/** Ends the session when `error` is a 401; true when it was. */
export function expireIfUnauthorized(error: unknown): boolean {
  if (!isUnauthorized(error)) return false;
  expireSession(backendErrorMessage(error));
  return true;
}

export function onSessionExpired(listener: Listener): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

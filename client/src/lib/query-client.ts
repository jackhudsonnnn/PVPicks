import { MutationCache, QueryCache, QueryClient } from "@tanstack/react-query";
import { isTransient } from "./api-client";
import { expireIfUnauthorized } from "./session-expiry";

/**
 * Whether a failed read is worth one more try: only when no answer came back (a dropped connection) or the server
 * failed (5xx). A refusal (4xx) or an unreadable answer would fail the same way again.
 */
export function shouldRetry(failures: number, error: unknown): boolean {
  return failures < 1 && isTransient(error);
}

/**
 * The app's query cache: reads retry once on a dropped connection or a server failure, never on a refusal, and any
 * read or write the server answers with 401 ends the session (`lib/session-expiry.ts`), so no view handles that
 * itself.
 */
export function createQueryClient() {
  return new QueryClient({
    queryCache: new QueryCache({ onError: (error) => void expireIfUnauthorized(error) }),
    mutationCache: new MutationCache({ onError: (error) => void expireIfUnauthorized(error) }),
    defaultOptions: { queries: { retry: shouldRetry } },
  });
}

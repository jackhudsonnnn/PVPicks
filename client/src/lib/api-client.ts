import { z } from "zod";
import { recordApiCall } from "./perf-samples";

/** Every API id is a UUID; checking first turns a malformed route parameter into a 404 without a request. */
export const idSchema = z.guid();

export class BackendError extends Error {
  constructor(
    message: string,
    readonly status?: number,
    readonly code?: string,
    /** The server's message: one plain sentence for the player, shown as is (never reworded here). */
    readonly detail?: string,
  ) {
    super(message);
    this.name = "BackendError";
  }
}

/** An id as a URL path segment; one that isn't an id is a 404 before any request (`missing` is its message). */
export function idSegment(id: string, missing: string) {
  if (!idSchema.safeParse(id).success) throw new BackendError(missing, 404);
  return encodeURIComponent(id);
}

/** A 401 means the server no longer recognizes the session. */
export function isUnauthorized(error: unknown): error is BackendError {
  return error instanceof BackendError && error.status === 401;
}

/**
 * The last body of each recent GET and its ETag, in memory only (reads are `no-store`, so the browser keeps nothing
 * on disk). A refetch sends `If-None-Match`; the server answers 304 when the body would be identical, and
 * `request()` hands back the remembered one. Cleared on sign-out (`forgetReads`). ADR 0007.
 */
const remembered = new Map<string, { etag: string; text: string }>();
const REMEMBER_READS = 300;
const REMEMBER_BYTES = 512 * 1024;

/** Drops every remembered read: the next request for each is a full one. */
export function forgetReads() {
  remembered.clear();
}

const errorBody = z.object({ code: z.string(), message: z.string() });

export async function request(path: string, init?: RequestInit): Promise<Response> {
  const started = performance.now();
  const method = init?.method ?? "GET";
  const prior = method === "GET" ? remembered.get(path) : undefined;
  let headers = init?.headers;
  if (prior) {
    headers = new Headers(init?.headers);
    headers.set("If-None-Match", prior.etag);
  }
  let response: Response;
  try {
    response = await fetch(`/api${path}`, {
      ...init,
      ...(headers ? { headers } : {}),
      credentials: "same-origin",
      cache: "no-store",
    });
  } catch (error) {
    // An aborted request (a query cancelled on navigation) isn't a failure worth reporting.
    if (!(error instanceof DOMException && error.name === "AbortError"))
      recordApiCall(method, path, 0, performance.now() - started);
    throw error;
  }
  recordApiCall(method, path, response.status, performance.now() - started);
  if (response.status === 304 && prior) {
    // Most recently used last, so the oldest is the one dropped.
    remembered.delete(path);
    remembered.set(path, prior);
    return new Response(prior.text, {
      status: 200,
      headers: { "Content-Type": "application/json", ETag: prior.etag },
    });
  }
  if (!response.ok) {
    // Every error body is {code, message}: the code is for behaviour, the message is for the player.
    let code: string | undefined;
    let detail: string | undefined;
    try {
      const parsed = errorBody.safeParse(await response.json());
      if (parsed.success) ({ code, message: detail } = parsed.data);
    } catch (error) {
      if (!(error instanceof SyntaxError)) throw error;
    }
    throw new BackendError("Backend request failed.", response.status, code, detail);
  }
  const etag = response.headers.get("ETag");
  if (method === "GET" && etag) {
    const text = await response.text();
    remembered.delete(path);
    if (text.length <= REMEMBER_BYTES) {
      remembered.set(path, { etag, text });
      if (remembered.size > REMEMBER_READS) remembered.delete(remembered.keys().next().value!);
    }
    return new Response(text, { status: response.status, headers: response.headers });
  }
  return response;
}

/** The server sent something this client can't use: a mismatch between the two, never the player's doing. */
export function unexpectedResponse() {
  return new BackendError("The backend returned an unexpected response.");
}

/** A response body held to its schema. */
export function parsed<T>(value: unknown, schema: z.ZodType<T, unknown>): T {
  const result = schema.safeParse(value);
  if (!result.success) throw unexpectedResponse();
  return result.data;
}

export async function read<T>(response: Response, schema: z.ZodType<T>): Promise<T> {
  let value: unknown;
  try {
    value = await response.json();
  } catch (error) {
    if (error instanceof SyntaxError) throw new BackendError("The backend returned invalid JSON.");
    throw error;
  }
  return parsed(value, schema);
}

let csrfToken: Promise<string> | null = null;

/**
 * The CSRF token every write sends, fetched once and kept: it only changes when a sign-in or sign-out rotates the
 * cookie. `write()` refetches it when the server refuses it (a sign-in in another tab rotated it).
 */
export function csrf(): Promise<string> {
  if (csrfToken) return csrfToken;
  const pending = request("/auth/csrf")
    .then((response) => read(response, z.object({ token: z.string().min(1) })))
    .then(({ token }) => token);
  csrfToken = pending;
  // A failed fetch isn't kept: the next write tries again.
  pending.catch(() => {
    if (csrfToken === pending) csrfToken = null;
  });
  return pending;
}

/** Drops the kept CSRF token; the next write fetches a new one. After every sign-in and sign-out. */
export function forgetCsrf() {
  csrfToken = null;
}

/**
 * Sends a write (POST, PUT, PATCH, DELETE) with the CSRF token and, for retry-safe writes, an `Idempotency-Key`. A
 * refused token (`bad_csrf`: rotated since it was fetched) is refetched and the write sent once more; the server
 * refuses it before doing anything, so the second send is the only one that can act.
 */
export async function write(
  path: string,
  method: "POST" | "PUT" | "PATCH" | "DELETE",
  { body, key }: { body?: object; key?: string } = {},
): Promise<Response> {
  if (key !== undefined && (!key || key.length > 255)) throw new BackendError("Invalid retry key.");
  const send = async () =>
    request(path, {
      method,
      headers: {
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
        "X-CSRF-TOKEN": await csrf(),
        ...(key === undefined ? {} : { "Idempotency-Key": key }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  try {
    return await send();
  } catch (error) {
    if (!(error instanceof BackendError && error.code === "bad_csrf")) throw error;
    forgetCsrf();
    return send();
  }
}

/** A retry-safe write: the same `key` on a retry makes the server answer as before instead of acting twice. */
export function mutationRequest(
  path: string,
  method: "POST" | "PUT" | "PATCH" | "DELETE",
  key: string,
  body?: object,
): Promise<Response> {
  return write(path, method, body === undefined ? { key } : { key, body });
}

/** The 401 sentence for when the server's own didn't come with it (the same words as the server's). */
export const SIGNED_OUT = "You're signed out. Sign in again to keep going.";

/** A failure that may pass on its own: no answer came back (a dropped connection) or the server failed (5xx). */
export function isTransient(error: unknown): boolean {
  if (error instanceof BackendError) return (error.status ?? 0) >= 500;
  return error instanceof TypeError;
}

/**
 * What to tell the player about a failed request: the server's own message whenever it sent one (the server owns
 * every error's wording), else a plain fallback for when no answer came back (a proxy page, a dropped connection).
 */
export function backendErrorMessage(error: unknown): string {
  if (error instanceof BackendError) {
    if (error.detail) return error.detail;
    if (error.status === undefined) return error.message;
    if (error.status === 401) return SIGNED_OUT;
    if (error.status === 404) return "That isn't here anymore. Refresh and try again.";
    return "Something went wrong on our side. Try again in a moment.";
  }
  if (error instanceof TypeError)
    return "Couldn't reach the server. Check your connection and try again.";
  return "Something went wrong. Try again.";
}

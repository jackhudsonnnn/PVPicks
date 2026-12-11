/**
 * The buffer of browser timings the admin Perf tab reports (`perf.ts` sends them). `request()` records each API call
 * here; it has no imports, so the HTTP client and the reporter can both use it.
 */

export interface Sample {
  kind: "api" | "page" | "lcp";
  method?: string;
  path: string;
  status?: number;
  ms: number;
}

const MAX_BUFFER = 200;
const BATCH = 100;
let buffer: Sample[] = [];

export function push(sample: Sample) {
  if (buffer.length >= MAX_BUFFER) return;
  buffer.push(sample);
}

/** Called by `request()` for each API call; status 0 means no response. */
export function recordApiCall(method: string, path: string, status: number, ms: number) {
  if (path.startsWith("/perf")) return;
  push({
    kind: "api",
    method: method.toUpperCase(),
    path: path.split("?")[0] ?? path,
    status,
    ms: Math.round(ms),
  });
}

export function takeSamples(limit = BATCH): Sample[] {
  const taken = buffer.slice(0, limit);
  buffer = buffer.slice(limit);
  return taken;
}

/** Drops what's waiting, when reporting stops (sign-out): one account's timings never go out with the next. */
export function clearSamples() {
  buffer = [];
}

import {
  useQueryClient,
  type InvalidateQueryFilters,
  type QueryClient,
  type QueryKey,
} from "@tanstack/react-query";

/**
 * How often other people's changes may refetch one of Home's queries (docs/site/adr/0006-realtime-fan-out.md). Your
 * own actions refresh at once (they invalidate directly), so this only delays what others did, by up to 5 s.
 */
const INVALIDATE_WINDOW_MS = 5000;

type Timer = (run: () => void, ms: number) => void;

/**
 * Runs each key's task at once, then at most once more per window however often it's asked for: a burst of
 * changes refetches at its start and once after it, never once per change, and the latest change is never missed.
 */
export class KeyedThrottle {
  private readonly open = new Map<string, boolean>();

  constructor(
    private readonly windowMs = INVALIDATE_WINDOW_MS,
    private readonly timer: Timer = (run, ms) => void setTimeout(run, ms),
  ) {}

  run(key: string, task: () => void) {
    if (this.open.has(key)) {
      this.open.set(key, true);
      return;
    }
    task();
    this.open.set(key, false);
    this.close(key, task);
  }

  private close(key: string, task: () => void) {
    this.timer(() => {
      if (!this.open.get(key)) {
        this.open.delete(key);
        return;
      }
      task();
      this.open.set(key, false);
      this.close(key, task);
    }, this.windowMs);
  }
}

const throttles = new WeakMap<QueryClient, KeyedThrottle>();

/**
 * Invalidates queries for a realtime event, coalescing bursts per key. Home hears every table's changes on one
 * feed, so a busy evening can bring several events a second for the same list; this refetches it at most once every
 * five seconds instead.
 */
export function useInvalidateSoon(): (
  queryKey: QueryKey,
  predicate?: InvalidateQueryFilters["predicate"],
) => void {
  const queryClient = useQueryClient();
  let throttle = throttles.get(queryClient);
  if (!throttle) {
    throttle = new KeyedThrottle();
    throttles.set(queryClient, throttle);
  }
  const shared = throttle;
  return (queryKey, predicate) =>
    shared.run(
      JSON.stringify(queryKey),
      () => void queryClient.invalidateQueries({ queryKey, ...(predicate ? { predicate } : {}) }),
    );
}

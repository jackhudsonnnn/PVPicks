import { useLatest } from "./use-latest";
import { useEffect, useMemo, useRef, useState } from "react";
import { toast } from "sonner";
import { z } from "zod";
import { BackendError, backendErrorMessage } from "./api-client";
import { expireIfUnauthorized } from "./session-expiry";

const safeRetryMs = 23 * 60 * 60 * 1000;

/** A note on an action that went through but changed nothing (no one added, say): shown without the success check. */
export type Note = { text: string; neutral: true };

/** The retry keys of actions this tab is sending right now, whichever screen started them. */
const sendingHere = new Set<string>();
/** Fires a storage key when its saved action changes in this tab (the browser's storage event only tells other tabs). */
const savedHere = new EventTarget();

/**
 * Runs an action with a retry key, so a lost answer can be retried safely. One is sent at a time. Screens show an
 * action at once by laying `sending` over the server's data (`withSent…` helpers) and never write a guess into the
 * query cache, so a refusal needs no undo: the action drops out of `sending` and the server's data shows again.
 */
export function useRetryableMutation<Intent>({
  storageKey,
  intentSchema,
  execute,
  refresh,
  checkDescription,
  lineUp,
  onNotDone,
}: {
  storageKey: string;
  intentSchema: z.ZodType<Intent>;
  /**
   * Performs the action; may return a note worth telling the user (shown as a toast: a success, or a plain one when
   * `neutral`, for an action that went through but changed nothing). Without one, success is silent: the refreshed
   * screen shows what changed.
   */
  execute: (intent: Intent, key: string) => Promise<string | Note | void>;
  /** Reloads what the action can change; runs once its outcome is known or the saved action is cleared. */
  refresh: (intent: Intent) => Promise<unknown> | void;
  checkDescription: string;
  /**
   * Which actions may be started while another is being sent: they wait their turn, in order. Only for actions shown at
   * once whose repeat does no harm; anything else is ignored meanwhile (a second tap on Hit must not hit twice), so
   * its button is disabled while `busy`.
   */
  lineUp?: (intent: Intent) => boolean;
  /** The action certainly didn't happen (refused, or dropped while it waited), to give back what the user typed. */
  onNotDone?: (intent: Intent) => void;
}) {
  const pendingSchema = z.object({
    intent: intentSchema,
    key: z.guid(),
    createdAt: z.number().int().nonnegative(),
  });
  type Pending = z.infer<typeof pendingSchema>;
  // Saved in localStorage so every tab of this browser sees the same uncertain action and
  // blocks new ones until it is retried or cleared. Other devices reconcile from server reads.
  function load(): { pending: Pending | null; error: string | null } {
    try {
      const raw = localStorage.getItem(storageKey);
      if (raw === null) return { pending: null, error: null };
      const result = pendingSchema.safeParse(JSON.parse(raw));
      return result.success
        ? { pending: result.data, error: null }
        : { pending: null, error: "The saved retry is invalid." };
    } catch {
      return { pending: null, error: "Retry storage is unavailable or invalid." };
    }
  }
  const [saved, setSaved] = useState(load);
  const reload = useLatest(load);
  useEffect(() => {
    function sync(event: StorageEvent) {
      if (event.key === storageKey || event.key === null) setSaved(reload.current());
    }
    const syncHere = () => setSaved(reload.current());
    window.addEventListener("storage", sync);
    savedHere.addEventListener(storageKey, syncHere);
    return () => {
      window.removeEventListener("storage", sync);
      savedHere.removeEventListener(storageKey, syncHere);
    };
  }, [storageKey, reload]);
  const [message, setMessage] = useState<string | null>(null);
  const [succeeded, setSucceeded] = useState(false);
  const [busy, setBusy] = useState(false);
  // Actions on their way, oldest first: the one being sent, those lined up behind it, and accepted ones until the
  // screen has the server's answer.
  const [sent, setSent] = useState<Pending[]>([]);
  const waiting = useRef<Pending[]>([]);
  const locked = useRef(false);
  const sending = useMemo(() => sent.map((action) => action.intent), [sent]);
  const latestNotDone = useLatest(onNotDone);

  function persist(pending: Pending | null): boolean {
    try {
      if (pending) localStorage.setItem(storageKey, JSON.stringify(pending));
      else localStorage.removeItem(storageKey);
      setSaved({ pending, error: null });
      return true;
    } catch {
      setSaved((current) => ({ ...current, error: "Retry storage is unavailable." }));
      return false;
    }
  }

  const forget = (...actions: Pending[]) =>
    setSent((current) => current.filter((action) => !actions.includes(action)));

  /** Drops the actions still waiting, which were never sent; true if there were any. */
  function dropWaiting(): boolean {
    const dropped = waiting.current;
    waiting.current = [];
    if (dropped.length === 0) return false;
    forget(...dropped);
    dropped.forEach((action) => latestNotDone.current?.(action.intent));
    return true;
  }

  /** Sends one action; true when its outcome is settled, so the next in line may go. */
  async function send(pending: Pending, retrying: boolean): Promise<boolean> {
    const age = Date.now() - pending.createdAt;
    if (age < 0 || age >= safeRetryMs) {
      forget(pending);
      setMessage(
        `This action is too old to retry safely. Check ${checkDescription} before clearing it.`,
      );
      return false;
    }
    setMessage(null);
    setSucceeded(false);
    try {
      const note = await execute(pending.intent, pending.key);
      const saved = persist(null);
      if (saved) {
        setSucceeded(true);
        if (typeof note === "string") toast.success(note);
        else if (note) toast(note.text);
      }
      // Shown as sent until the refreshed screen has it, so it doesn't flick back in between.
      void Promise.resolve(refresh(pending.intent)).finally(() => forget(pending));
      return saved;
    } catch (error) {
      forget(pending);
      // A refusal (including a limit's 429) means the action didn't happen: show the server's message.
      if (
        error instanceof BackendError &&
        [400, 401, 403, 404, 409, 429].includes(error.status ?? 0)
      ) {
        if (retrying) {
          if (!expireIfUnauthorized(error)) {
            setMessage(
              `The retry was rejected, but the original action may have succeeded. Check ${checkDescription} before clearing it.`,
            );
            void refresh(pending.intent);
          }
          return false;
        }
        const saved = persist(null);
        if (expireIfUnauthorized(error)) return false;
        if (!saved) return false;
        toast.error(backendErrorMessage(error));
        latestNotDone.current?.(pending.intent);
        void refresh(pending.intent);
        // Past a limit, the ones behind it would only be refused too.
        return error.status !== 429;
      }
      setMessage(
        "The action's outcome is unknown. Retry the same action before making other changes.",
      );
      return false;
    }
  }

  async function run(first: Pending, retrying: boolean) {
    if (locked.current) return;
    locked.current = true;
    setBusy(true);
    setSent((current) => [...current, first]);
    let next: Pending | undefined = first;
    while (next) {
      const pending: Pending = next;
      sendingHere.add(pending.key);
      savedHere.dispatchEvent(new Event(storageKey));
      const settled = await send(pending, retrying && pending === first);
      sendingHere.delete(pending.key);
      next = settled ? waiting.current.shift() : undefined;
      if (next && !persist(next)) {
        waiting.current.unshift(next);
        next = undefined;
      }
    }
    if (dropWaiting())
      setMessage((current) => current && `${current} What you did after it wasn't saved.`);
    locked.current = false;
    setBusy(false);
    savedHere.dispatchEvent(new Event(storageKey));
  }

  // Another screen in this tab may still be sending its action (you left it right after a tap): that's busy, not an
  // unknown outcome.
  const sendingElsewhere = !!saved.pending && sendingHere.has(saved.pending.key);

  return {
    /** Hides the last result (message, and the success flag). */
    dismiss: () => {
      setMessage(null);
      setSucceeded(false);
    },
    /** The last action went through; for screens that show their own "done" state. */
    succeeded,
    pending: saved.pending,
    storageError: saved.error,
    message,
    /** An action is being sent. Disables only what can't line up (see `lineUp`). */
    busy: busy || sendingElsewhere,
    /** Nothing can start until an unknown outcome is settled, or storage works again. Disables everything. */
    blocked: !!saved.error || (!!saved.pending && !busy),
    /**
     * The actions on their way, oldest first (each stays until the screen has the server's answer), to show at once.
     * Same array until it changes.
     */
    sending,
    start: (intent: Intent) => {
      const pending = { intent, key: crypto.randomUUID(), createdAt: Date.now() };
      if (locked.current) {
        if (!lineUp?.(intent)) return;
        waiting.current.push(pending);
        setSent((current) => [...current, pending]);
        return;
      }
      if (saved.pending || saved.error) return;
      if (persist(pending)) void run(pending, false);
      else onNotDone?.(intent);
    },
    retry: () => {
      if (saved.pending && !saved.error) void run(saved.pending, true);
    },
    clearAfterReview: () => {
      if (!busy && saved.pending && persist(null)) {
        toast(`Saved action cleared. Check ${checkDescription} before making changes.`);
        void refresh(saved.pending.intent);
      }
    },
  };
}

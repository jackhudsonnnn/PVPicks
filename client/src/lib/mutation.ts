import { useLatest } from "./use-latest";
import { useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { z } from "zod";
import { BackendError, backendErrorMessage } from "./api-client";
import { expireIfUnauthorized } from "./session-expiry";

const safeRetryMs = 23 * 60 * 60 * 1000;

/** A note on an action that went through but changed nothing (no one added, say): shown without the success check. */
export type Note = { text: string; neutral: true };

export function useRetryableMutation<Intent>({
  storageKey,
  intentSchema,
  execute,
  refresh,
  checkDescription,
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
    window.addEventListener("storage", sync);
    return () => window.removeEventListener("storage", sync);
  }, [storageKey, reload]);
  const [message, setMessage] = useState<string | null>(null);
  const [succeeded, setSucceeded] = useState(false);
  const [busy, setBusy] = useState(false);
  // The action being sent, until the screen has the server's answer: screens show it at once (a pick lights up on tap)
  // and fall back to the server's state if it's refused.
  const [sending, setSending] = useState<Intent | null>(null);
  const locked = useRef(false);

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

  async function run(pending: Pending, retrying: boolean) {
    if (locked.current) return;
    const age = Date.now() - pending.createdAt;
    if (age < 0 || age >= safeRetryMs) {
      setMessage(
        `This action is too old to retry safely. Check ${checkDescription} before clearing it.`,
      );
      return;
    }
    locked.current = true;
    setBusy(true);
    setMessage(null);
    setSucceeded(false);
    setSending(pending.intent);
    try {
      const note = await execute(pending.intent, pending.key);
      if (persist(null)) {
        setSucceeded(true);
        if (typeof note === "string") toast.success(note);
        else if (note) toast(note.text);
      }
      // Shown as sent until the refreshed screen has it, so it doesn't flick back in between.
      void Promise.resolve(refresh(pending.intent)).finally(() =>
        setSending((current) => (current === pending.intent ? null : current)),
      );
    } catch (error) {
      setSending(null);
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
        } else if (persist(null)) {
          if (!expireIfUnauthorized(error)) {
            toast.error(backendErrorMessage(error));
            void refresh(pending.intent);
          }
        } else expireIfUnauthorized(error);
      } else {
        setMessage(
          "The action's outcome is unknown. Retry the same action before making other changes.",
        );
      }
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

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
    busy,
    /** The action on its way to the server (or just accepted, until the screen refreshes); null otherwise. */
    sending,
    start: (intent: Intent) => {
      if (locked.current || saved.pending || saved.error) return;
      const pending = { intent, key: crypto.randomUUID(), createdAt: Date.now() };
      if (persist(pending)) void run(pending, false);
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

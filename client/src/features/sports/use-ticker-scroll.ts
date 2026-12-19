import { useEffect, type RefObject } from "react";

/** How fast the strip moves on its own, in px per second (owner decision, 2026-12-19: half the old 32). */
export const TICKER_SPEED = 16;
/** After you scroll the strip yourself, it waits this long before moving again (owner decision, 2026-12-19). */
export const TICKER_RESUME_MS = 5000;

/**
 * The strip's next scroll position after `seconds`: forward at {@link TICKER_SPEED}, wrapping by `half` (the width
 * of one copy of the games) so the seam between the two copies never shows. A strip with nothing to scroll stays.
 */
export function nextTickerPosition(position: number, seconds: number, half: number): number {
  if (half <= 0) return position;
  const next = position + TICKER_SPEED * seconds;
  return next >= half ? next - half : next;
}

/**
 * Moves a horizontally scrollable strip on its own, and lets people scroll it: wheel, touch, a dragged scrollbar or
 * the keyboard pause it for {@link TICKER_RESUME_MS}, as do hovering it and focus inside it (until they end). With
 * reduced motion (the `reduce-motion` class) it never moves; it only scrolls.
 */
export function useTickerScroll(ref: RefObject<HTMLElement | null>, active: boolean) {
  useEffect(() => {
    const el = ref.current;
    if (!el || !active) return;
    let position = el.scrollLeft;
    let resumeAt = 0;
    let hovered = false;
    let focused = false;
    let touching = false;
    let last: number | null = null;
    let frame = 0;

    const pause = () => {
      resumeAt = performance.now() + TICKER_RESUME_MS;
    };
    const tick = (now: number) => {
      const seconds = last === null ? 0 : Math.min((now - last) / 1000, 0.1);
      last = now;
      const still =
        hovered ||
        focused ||
        touching ||
        now < resumeAt ||
        document.documentElement.classList.contains("reduce-motion");
      if (still) {
        position = el.scrollLeft;
      } else {
        // The copy of the games after the first ends where the scroll can wrap back without a visible jump.
        position = nextTickerPosition(position, seconds, el.scrollWidth / 2);
        el.scrollLeft = position;
      }
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);

    const listeners: [keyof HTMLElementEventMap, EventListener][] = [
      ["wheel", pause],
      ["keydown", pause],
      ["pointerdown", pause],
      ["touchstart", () => (touching = true)],
      ["touchend", () => ((touching = false), pause())],
      ["touchcancel", () => ((touching = false), pause())],
      ["pointerenter", (e) => (hovered = (e as PointerEvent).pointerType === "mouse")],
      ["pointerleave", () => (hovered = false)],
      ["focusin", () => (focused = true)],
      ["focusout", () => (focused = false)],
    ];
    for (const [type, listener] of listeners)
      el.addEventListener(type, listener, { passive: true });
    return () => {
      cancelAnimationFrame(frame);
      for (const [type, listener] of listeners) el.removeEventListener(type, listener);
    };
  }, [ref, active]);
}

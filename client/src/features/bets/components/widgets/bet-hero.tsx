import { Info, type LucideIcon } from "lucide-react";
import { useLayoutEffect, useRef } from "react";
import { cn } from "@/lib/utils";

/**
 * The top of a bet in the middle of the felt: the mode and the wager on their own lines (white, then green) with the
 * mode's icon as tall as both, then the question. `large` draws it a size up (a big phone; `sm` screens already are).
 * With `onDetails`, a circled i right after the last word opens the bet's details, as on a ticket. The question keeps to
 * its line limit, three on a phone's full look and two otherwise (owner decision, 2026-12-10): a longer one is set
 * smaller until it fits (`useFitLines`).
 */
export function BetHero({
  icon: Icon,
  mode,
  wager,
  question,
  large = false,
  onDetails,
}: {
  icon: LucideIcon;
  mode: string;
  wager: string;
  question?: string | undefined;
  large?: boolean;
  onDetails?: (() => void) | undefined;
}) {
  const title = useFitLines<HTMLHeadingElement>(question);
  // Beside the question it scales with the text (so it fits the same two lines); beside the mode's name, a fixed size.
  const info = (inline: boolean) =>
    onDetails && (
      <button
        type="button"
        onClick={onDetails}
        aria-label="Details"
        className={cn(
          "relative inline-flex items-center justify-center rounded-full tracking-normal text-muted-foreground transition-colors after:absolute after:-inset-2 hover:text-foreground",
          inline ? "ml-[0.3em] size-[1em] align-[-0.1em]" : "ml-1.5 size-4 align-middle",
        )}
      >
        <Info className={inline ? "size-[0.85em]" : "size-4"} />
      </button>
    );
  return (
    <div className="flex max-w-full flex-col items-center gap-2 text-center compact:gap-1 sm:gap-3">
      <div
        className={cn(
          "flex max-w-full items-center gap-2 font-mono font-bold uppercase leading-tight tracking-[0.2em] compact:tracking-[0.12em]",
          large ? "text-xs" : "text-[10px] sm:text-xs",
        )}
      >
        <Icon
          className={cn(
            "shrink-0 text-foreground",
            large ? "size-8" : "size-6 compact:size-5 sm:size-8",
          )}
          aria-hidden
        />
        <div className="min-w-0 text-left compact:flex compact:flex-wrap compact:items-baseline compact:gap-x-2">
          <p className="text-foreground">
            {mode}
            {/* No question (Hold'em): after the mode's name, since the wager line can wrap. */}
            {!question && info(false)}
          </p>
          <p className="text-primary">{wager}</p>
        </div>
      </div>
      {question && (
        <h2
          ref={title}
          className="line-clamp-3 break-words font-display text-xl font-bold leading-tight compact:line-clamp-2 compact:text-lg sm:line-clamp-2 sm:text-2xl"
        >
          {question}
          {info(true)}
        </h2>
      )}
    </div>
  );
}

/** Smallest the question is set to fit its lines; past that the clamp cuts it short. */
const MIN_PX = 10;

/**
 * Sets the element's text smaller, a pixel at a time, until it takes no more lines than its `line-clamp` allows (two
 * when it has none); again whenever its width or `text` changes.
 */
function useFitLines<T extends HTMLElement>(text: string | undefined) {
  const ref = useRef<T>(null);
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const fit = () => {
      el.style.fontSize = "";
      const style = getComputedStyle(el);
      let size = parseFloat(style.fontSize);
      const max = parseInt(style.webkitLineClamp, 10) || 2;
      // The text's own lines, clamped ones included; not `scrollHeight`, which also counts the circled i's wider tap
      // area hanging below the last line.
      const range = document.createRange();
      range.selectNodeContents(el);
      // (jsdom has no layout: there, the element's own height.)
      const height = () =>
        typeof range.getBoundingClientRect === "function"
          ? range.getBoundingClientRect().height
          : el.scrollHeight;
      const lines = () => height() / parseFloat(getComputedStyle(el).lineHeight);
      while (lines() > max + 0.1 && size > MIN_PX) {
        size -= 1;
        el.style.fontSize = `${size}px`;
      }
    };
    fit();
    // The display font may load after the first fit, and it's narrower than the fallback: fit again then.
    const fonts = typeof document !== "undefined" ? document.fonts : undefined;
    void fonts?.ready.then(fit);
    fonts?.addEventListener("loadingdone", fit);
    if (typeof ResizeObserver === "undefined")
      return () => fonts?.removeEventListener("loadingdone", fit);
    // Width only: refitting changes the height, which mustn't refit again.
    let width = el.clientWidth;
    const observer = new ResizeObserver(() => {
      if (el.clientWidth === width) return;
      width = el.clientWidth;
      fit();
    });
    observer.observe(el);
    return () => {
      observer.disconnect();
      fonts?.removeEventListener("loadingdone", fit);
    };
  }, [text]);
  return ref;
}

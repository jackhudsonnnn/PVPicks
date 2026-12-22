/**
 * For an open sheet or dialog: a tap on a toast isn't a tap outside it. Toasts sit outside every modal (they're the
 * app's), so without this a toast's own button (Undo) would close the sheet under it. Wraps the modal's own handler.
 */
export function keepOpenForToasts<
  E extends { target: EventTarget | null; preventDefault: () => void },
>(handler?: (event: E) => void) {
  return (event: E) => {
    handler?.(event);
    if (event.target instanceof Element && event.target.closest("[data-sonner-toaster]"))
      event.preventDefault();
  };
}

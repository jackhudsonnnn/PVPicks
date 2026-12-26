/**
 * Copies text that's still being fetched, from a tap. Safari only lets a page write to the clipboard during the tap
 * itself, so the write starts at once and is handed the promise. Throws when the text can't be fetched or the
 * browser doesn't allow copying.
 */
export async function copyText(text: Promise<string>): Promise<void> {
  if (typeof ClipboardItem !== "undefined" && navigator.clipboard?.write) {
    const blob = text.then((value) => new Blob([value], { type: "text/plain" }));
    // A failed fetch is reported by the await below, not as an unhandled rejection too.
    blob.catch(() => {});
    try {
      await navigator.clipboard.write([new ClipboardItem({ "text/plain": blob })]);
      return;
    } catch {
      // A browser that doesn't take a promise here (or a failed fetch, which throws again below).
    }
  }
  await navigator.clipboard.writeText(await text);
}

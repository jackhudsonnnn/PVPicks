/**
 * Felt colors for the card-room table: a hue and chroma (OKLCH). Each theme sets the
 * lightness (`styles.css`, "Card-room felt"), so every color stays dark enough for the felt's light text.
 */
export interface Felt {
  id: string;
  name: string;
  hue: number;
  chroma: number;
  /**
   * Lightness added to the theme's cloth (dark mode; light mode takes a quarter of it): pinks, golds and silvers
   * need a brighter cloth to read as themselves. At most 0.12, which keeps the felt's white text readable; below zero
   * darkens it (the dark grey).
   */
  lift: number;
}

/**
 * Five cloths, each its own color family (owner decisions, 2026-12-09: a handful that look good, not every shade; no
 * red; a dark grey once the cards went back to white faces, now the default). A saved id that's gone falls back to the default (`feltFor`).
 */
export const FELTS: readonly Felt[] = [
  { id: "grey", name: "Dark grey", hue: 0, chroma: 0, lift: -0.06 },
  { id: "classic", name: "Classic green", hue: 152, chroma: 0.08, lift: 0 },
  { id: "royal", name: "Royal blue", hue: 262, chroma: 0.14, lift: 0.02 },
  { id: "purple", name: "Purple", hue: 310, chroma: 0.14, lift: 0.02 },
  { id: "teal", name: "Teal", hue: 190, chroma: 0.09, lift: 0 },
];

/** The default, first in the list (owner decision, 2026-12-14). */
export const DEFAULT_FELT = "grey";

/** The felt for a saved id; an unknown one (a removed color, a bad value) is the default. */
export const feltFor = (id: string | undefined): Felt =>
  FELTS.find((f) => f.id === id) ?? FELTS[0]!;

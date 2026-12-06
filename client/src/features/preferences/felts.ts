/**
 * Felt colors for the card-room table and the card-game tickets: a hue and chroma (OKLCH). Each theme sets the
 * lightness (`styles.css`, "Card-room felt"), so every color stays dark enough for the felt's light text.
 */
export interface Felt {
  id: string;
  name: string;
  hue: number;
  chroma: number;
  /**
   * Lightness added to the theme's cloth (dark mode; light mode takes a quarter of it): pinks, golds and silvers
   * need a brighter cloth to read as themselves. At most 0.12, which keeps the felt's white text readable.
   */
  lift: number;
}

export const FELTS: readonly Felt[] = [
  // Greens
  { id: "classic", name: "Classic green", hue: 152, chroma: 0.08, lift: 0 },
  { id: "emerald", name: "Emerald", hue: 162, chroma: 0.12, lift: 0.04 },
  { id: "lime", name: "Lime", hue: 130, chroma: 0.13, lift: 0.06 },
  { id: "olive", name: "Olive", hue: 110, chroma: 0.08, lift: 0 },
  // Blues
  { id: "teal", name: "Teal", hue: 190, chroma: 0.09, lift: 0 },
  { id: "turquoise", name: "Turquoise", hue: 200, chroma: 0.11, lift: 0.07 },
  { id: "sky", name: "Sky", hue: 235, chroma: 0.1, lift: 0.09 },
  { id: "royal", name: "Royal blue", hue: 262, chroma: 0.14, lift: 0.02 },
  { id: "navy", name: "Navy", hue: 258, chroma: 0.08, lift: -0.05 },
  // Purples
  { id: "indigo", name: "Indigo", hue: 280, chroma: 0.12, lift: 0 },
  { id: "lavender", name: "Lavender", hue: 298, chroma: 0.09, lift: 0.11 },
  { id: "purple", name: "Purple", hue: 310, chroma: 0.14, lift: 0.02 },
  { id: "plum", name: "Plum", hue: 330, chroma: 0.08, lift: -0.03 },
  // Pinks
  { id: "hot-pink", name: "Hot pink", hue: 352, chroma: 0.17, lift: 0.1 },
  { id: "magenta", name: "Magenta", hue: 335, chroma: 0.18, lift: 0.05 },
  { id: "bubblegum", name: "Bubblegum", hue: 345, chroma: 0.12, lift: 0.12 },
  { id: "rose", name: "Rose", hue: 5, chroma: 0.12, lift: 0.08 },
  { id: "blush", name: "Blush", hue: 15, chroma: 0.07, lift: 0.12 },
  // Reds and oranges
  { id: "crimson", name: "Crimson", hue: 24, chroma: 0.16, lift: 0 },
  { id: "burgundy", name: "Burgundy", hue: 12, chroma: 0.1, lift: -0.04 },
  { id: "coral", name: "Coral", hue: 35, chroma: 0.14, lift: 0.1 },
  { id: "orange", name: "Burnt orange", hue: 50, chroma: 0.14, lift: 0.04 },
  // Golds
  { id: "gold", name: "Gold", hue: 88, chroma: 0.12, lift: 0.11 },
  { id: "champagne", name: "Champagne", hue: 80, chroma: 0.06, lift: 0.12 },
  { id: "bronze", name: "Bronze", hue: 65, chroma: 0.09, lift: 0.03 },
  { id: "copper", name: "Copper", hue: 42, chroma: 0.11, lift: 0.06 },
  // Silvers and greys
  { id: "silver", name: "Silver", hue: 250, chroma: 0.012, lift: 0.12 },
  { id: "platinum", name: "Platinum", hue: 90, chroma: 0.01, lift: 0.09 },
  { id: "gunmetal", name: "Gunmetal", hue: 240, chroma: 0.025, lift: 0.02 },
  { id: "charcoal", name: "Charcoal", hue: 0, chroma: 0, lift: -0.06 },
];

export const DEFAULT_FELT = "classic";

/** The felt for a saved id; an unknown one (a removed color, a bad value) is the default. */
export const feltFor = (id: string | undefined): Felt =>
  FELTS.find((f) => f.id === id) ?? FELTS[0]!;

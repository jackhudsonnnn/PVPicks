/**
 * Felt colors for the card-room table and the card-game tickets: a hue and chroma (OKLCH). Each theme sets the
 * lightness (`styles.css`, "Card-room felt"), so every color stays dark enough for the felt's light text.
 */
export interface Felt {
  id: string;
  name: string;
  hue: number;
  chroma: number;
}

export const FELTS: readonly Felt[] = [
  { id: "classic", name: "Classic green", hue: 152, chroma: 0.08 },
  { id: "emerald", name: "Emerald", hue: 160, chroma: 0.11 },
  { id: "forest", name: "Forest", hue: 140, chroma: 0.07 },
  { id: "pine", name: "Pine", hue: 170, chroma: 0.06 },
  { id: "jade", name: "Jade", hue: 178, chroma: 0.09 },
  { id: "teal", name: "Teal", hue: 195, chroma: 0.08 },
  { id: "turquoise", name: "Turquoise", hue: 205, chroma: 0.1 },
  { id: "ocean", name: "Ocean", hue: 225, chroma: 0.09 },
  { id: "royal", name: "Royal blue", hue: 260, chroma: 0.13 },
  { id: "navy", name: "Navy", hue: 255, chroma: 0.08 },
  { id: "midnight", name: "Midnight", hue: 265, chroma: 0.05 },
  { id: "indigo", name: "Indigo", hue: 275, chroma: 0.11 },
  { id: "violet", name: "Violet", hue: 290, chroma: 0.12 },
  { id: "purple", name: "Purple", hue: 305, chroma: 0.11 },
  { id: "plum", name: "Plum", hue: 325, chroma: 0.08 },
  { id: "magenta", name: "Magenta", hue: 340, chroma: 0.13 },
  { id: "berry", name: "Berry", hue: 355, chroma: 0.11 },
  { id: "burgundy", name: "Burgundy", hue: 15, chroma: 0.1 },
  { id: "crimson", name: "Crimson", hue: 22, chroma: 0.14 },
  { id: "red", name: "Red", hue: 28, chroma: 0.16 },
  { id: "rust", name: "Rust", hue: 40, chroma: 0.11 },
  { id: "orange", name: "Burnt orange", hue: 50, chroma: 0.12 },
  { id: "copper", name: "Copper", hue: 60, chroma: 0.1 },
  { id: "tan", name: "Tan", hue: 75, chroma: 0.06 },
  { id: "gold", name: "Gold", hue: 90, chroma: 0.1 },
  { id: "olive", name: "Olive", hue: 115, chroma: 0.08 },
  { id: "moss", name: "Moss", hue: 128, chroma: 0.07 },
  { id: "lime", name: "Lime", hue: 135, chroma: 0.12 },
  { id: "charcoal", name: "Charcoal", hue: 0, chroma: 0 },
  { id: "slate", name: "Slate", hue: 245, chroma: 0.02 },
];

export const DEFAULT_FELT = "classic";

/** The felt for a saved id; an unknown one (a removed color, a bad value) is the default. */
export const feltFor = (id: string | undefined): Felt =>
  FELTS.find((f) => f.id === id) ?? FELTS[0]!;

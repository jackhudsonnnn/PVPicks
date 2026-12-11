/** Account profile shapes. What a valid username looks like comes from the server (`useFormRules`). */

export type Hue = 1 | 2 | 3 | 4 | 5;
export const HUES: Hue[] = [1, 2, 3, 4, 5];

export interface Profile {
  username: string;
  hue: Hue;
}

/** Usernames are compared ignoring case and surrounding spaces; the server stores them lowercased. */
export const normalizeUsername = (raw: string) => raw.trim().toLowerCase();

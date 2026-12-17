/** Display preferences, saved on this device. */

import { DEFAULT_FELT } from "./felts";

export type ThemePref = "dark" | "light" | "device";
export type MotionPref = "device" | "reduced" | "full";

export interface DisplayPrefs {
  theme: ThemePref;
  motion: MotionPref;
  /** A `FELTS` id (felts.ts). */
  felt: string;
}

export const DEFAULT_DISPLAY: DisplayPrefs = {
  theme: "dark",
  motion: "device",
  felt: DEFAULT_FELT,
};

/** Maps the setting to motion's MotionConfig `reducedMotion`. */
export const MOTION_CONFIG: Record<MotionPref, "user" | "always" | "never"> = {
  device: "user",
  reduced: "always",
  full: "never",
};

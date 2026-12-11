import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { MotionConfig } from "motion/react";
import { SHARED_KEYS } from "@/lib/storage-keys";
import { z } from "zod";
import { readJson, writeJson } from "@/lib/storage";
import { DEFAULT_DISPLAY, MOTION_CONFIG, type DisplayPrefs } from "./display";
import { feltFor } from "./felts";

// Display settings stay with the device (theme, motion, felt color), signed in or not.

/** What may be saved: each setting on its own, so one unknown value (an old theme, say) only resets that one. */
const savedDisplay = z.object({
  theme: z.enum(["dark", "light", "device"]).optional().catch(undefined),
  motion: z.enum(["device", "reduced", "full"]).optional().catch(undefined),
  felt: z.string().optional().catch(undefined),
});

interface SettingsValue {
  display: DisplayPrefs;
  updateDisplay: (patch: Partial<DisplayPrefs>) => void;
}

const Ctx = createContext<SettingsValue | null>(null);

/** Applies display preferences to the whole page and owns the app-wide MotionConfig. */
export function SettingsProvider({ children }: { children: ReactNode }) {
  const [display, setDisplay] = useState<DisplayPrefs>(DEFAULT_DISPLAY);
  const current = useRef(display);
  current.current = display;

  // Read saved settings after hydration so server and client render the same first frame.
  useEffect(() => {
    const saved = readJson(SHARED_KEYS.display, savedDisplay, {});
    setDisplay({
      theme: saved.theme ?? DEFAULT_DISPLAY.theme,
      motion: saved.motion ?? DEFAULT_DISPLAY.motion,
      felt: saved.felt ?? DEFAULT_DISPLAY.felt,
    });
  }, []);

  useEffect(() => {
    // The felt color; the theme's CSS sets its lightness.
    const felt = feltFor(display.felt);
    document.documentElement.style.setProperty("--felt-h", String(felt.hue));
    document.documentElement.style.setProperty("--felt-c", String(felt.chroma));
    document.documentElement.style.setProperty("--felt-lift", String(felt.lift));
    const mq = window.matchMedia("(prefers-color-scheme: light)");
    const rm = window.matchMedia("(prefers-reduced-motion: reduce)");
    const apply = () => {
      const root = document.documentElement;
      const light = display.theme === "light" || (display.theme === "device" && mq.matches);
      root.classList.toggle("light", light);
      // CSS-only animations (e.g. switch thumbs) follow the same setting as motion animations.
      const reduced = display.motion === "reduced" || (display.motion === "device" && rm.matches);
      root.classList.toggle("reduce-motion", reduced);
    };
    apply();
    mq.addEventListener("change", apply);
    rm.addEventListener("change", apply);
    return () => {
      mq.removeEventListener("change", apply);
      rm.removeEventListener("change", apply);
    };
  }, [display]);

  const value: SettingsValue = {
    display,
    // Saved only on a user change, so applying (or re-applying) settings never overwrites what's stored.
    updateDisplay: (patch) => {
      const next = { ...current.current, ...patch };
      writeJson(SHARED_KEYS.display, next);
      setDisplay(next);
    },
  };

  return (
    <Ctx.Provider value={value}>
      <MotionConfig reducedMotion={MOTION_CONFIG[display.motion]}>{children}</MotionConfig>
    </Ctx.Provider>
  );
}

export function useSettings() {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error("useSettings must be used inside SettingsProvider");
  return ctx;
}

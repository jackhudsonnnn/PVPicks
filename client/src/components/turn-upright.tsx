import { Smartphone } from "lucide-react";

/**
 * Covers the app on a phone turned on its side (owner decision, 2026-12-10: P2Picks is laid out for phones held
 * upright; the felt has no room sideways). A browser tab can't lock the rotation, so this asks instead. Pure CSS (the
 * `phone-sideways:` variant in styles.css), so it never flashes while the page loads; tablets and desktops never see it.
 */
export function TurnUpright() {
  return (
    <div
      role="status"
      className="fixed inset-0 z-[100] hidden flex-col items-center justify-center gap-3 bg-background p-6 text-center phone-sideways:flex"
    >
      <Smartphone aria-hidden className="size-10 text-primary" />
      <p className="font-display text-2xl font-bold uppercase">Turn your phone upright</p>
      <p className="text-sm text-muted-foreground">P2Picks is laid out for a phone held upright.</p>
    </div>
  );
}

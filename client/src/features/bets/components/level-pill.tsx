import { SignalHigh, SignalLow, SignalMedium } from "lucide-react";
import type { ProposalOptions } from "@/features/bets/api";
import { useProposalOptions } from "@/features/bets/modes";

export type ModeLevel = ProposalOptions["modes"][number]["level"];

const LEVELS: Record<ModeLevel, { label: string; icon: typeof SignalLow }> = {
  beginner: { label: "Beginner", icon: SignalLow },
  medium: { label: "Medium", icon: SignalMedium },
  advanced: { label: "Advanced", icon: SignalHigh },
};

/**
 * A mode's level pill: how much a player needs to know to play it, from the server (`GET /modes`). Neutral, so it
 * isn't read as a bet status.
 */
export function LevelPill({ level }: { level: ModeLevel }) {
  const { label, icon: Icon } = LEVELS[level];
  return (
    <span className="inline-flex items-center gap-1 whitespace-nowrap rounded-full border border-foreground/20 px-2 py-0.5 font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
      <Icon aria-hidden className="size-3" />
      {label}
    </span>
  );
}

/** The level pill of one mode, read from the cached `GET /modes`; nothing until it's loaded. */
export function ModeLevelPill({ modeId }: { modeId: string }) {
  const level = useProposalOptions()?.modes.find((m) => m.id === modeId)?.level;
  return level ? <LevelPill level={level} /> : null;
}

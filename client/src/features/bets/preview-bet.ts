import type { Bet } from "./api";

/** What a bet will be, before it's proposed: its mode, wording and terms. */
export type PreviewTerms = Pick<Bet, "modeId" | "config" | "question" | "choices"> &
  Partial<Pick<Bet, "gameId" | "includesOvertime" | "settledBy">>;

/**
 * A bet as it will read once it's sent, for a preview ticket or Details (Propose's preview, a suggested bet): open,
 * nobody in yet, its clock starting at `at`, and nothing the viewer may do on it (a preview has no actions).
 */
export function previewBetFrom({
  id,
  terms,
  tableId,
  proposerId,
  wagerCents,
  windowSec,
  at,
}: {
  /** Any id unique among the previews on screen (it links nowhere). */
  id: string;
  terms: PreviewTerms;
  tableId: string;
  proposerId: string;
  wagerCents: number;
  windowSec: number;
  /** When the clock starts (ms). */
  at: number;
}): Bet {
  return {
    id,
    tableId,
    proposerId,
    ...terms,
    wagerCents,
    forFun: wagerCents === 0,
    status: "ACTIVE",
    locksAt: new Date(at + windowSec * 1000).toISOString(),
    createdAt: new Date(at).toISOString(),
    resultFinal: false,
    pickCount: 0,
    myPick: null,
    myParticipation: "not_joined",
    participantIds: [],
    viewerCanCall: false,
    viewerCanOverride: false,
    viewerCanJoin: false,
    viewerCanRematch: false,
    viewerCanVote: false,
  };
}

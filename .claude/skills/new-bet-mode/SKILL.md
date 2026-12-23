---
name: new-bet-mode
description: Checklist for adding a new P2Picks bet mode or changing an existing mode's rules (sports, custom, or card game like Jackblack/Hold'em). Use when the owner asks for a new mode, a new mode setting, or a rule change to how a mode plays, locks, resolves or pays out.
---

# Adding or changing a bet mode

Work through these phases in order. Don't write code until phase 1 is settled.

## 1. Design (ask the owner about real gaps)

- Write the rules out as you'd put them in `docs/site/reference/domain-rules.md`:
  who can propose, setup controls and their ranges/defaults, join/lock timing,
  how it resolves, washes, payouts, the points-limit hold (worst case), and
  timeouts.
- **Fairness check.** Use the `fairness-auditor` agent, or check yourself against
  the `## Fairness` section of domain-rules.md:
  - No information advantage: hidden choices until everyone has locked in. The
    server never sends another player's pending choice or hidden cards.
  - No structural edge for the proposer, host or dealer. Payouts are zero-sum
    between players.
  - Neutral tie-breaks and rounding. Leftover cents go one each to winners in a
    bet-seeded random order.
  - Sequential turns are only OK if every player holds every position equally
    often in a game (Hold'em's button cycle, Jackblack's rotating dealer).
    Nothing per-player may carry between hands (a stack, for example).
- List the open questions and ask them with AskUserQuestion before building.

## 2. Backend (`backend/app/src/main/java/com/p2picks/app/bets`)

- Register the mode in `common.BetTypes.MODES` (id, name and order; also
  `SPORTS_MODES` for a sports mode), which `ModeController.ALL` lists, and in
  `ModeController`'s availability check.
- Who may propose it, and why not: add its case to `common.ProposeRules.modeBlock`
  if it has its own switch or access setting. Every table read sends the result
  as `betting.modes` and the proposal writer refuses with the same sentence; the
  client reads `betting`, never its own permission check.
- Schema: add it to `bets_mode_check` (and `bets_game_required` if it has no
  game) in `V1__baseline.sql`. If the mode has its own access setting, add a
  `tables.<mode>_access` column like `holdem_access`. Use the `schema-change`
  skill for this, because edits to V1 mean a DB wipe. Also add it to
  `suggestions_mode_check` (in `V1__baseline.sql`; during the beta through a
  forward migration), and decide whether the suggested bets feed offers it
  (`suggestions/Candidates`, `Features` one-hot and `HandWeights`).
- Proposal, lock, resolution and payout follow the closest existing mode:
  - sports: one `SportsMode` class registered in `SportsModes` (proposal
    fields, wording and number rules, live stats, outcome, what it's settled
    from); `SportsDraftService`, `SportsProposalService`, `*LockRules`,
    `SportsResolutionService` and `BetLiveStats` ask it for the rest
  - custom: `U2Pick*`
  - card game: `<Mode>Game/Rules/Service/Controller`, `CardGames`,
    `CardShuffle` (commit-reveal), `CardGameWorker`
- The server computes everything, including permissions (`viewerCanCall`,
  `viewerCanJoin`, `viewerCanRematch`…), worst case, deltas and visibility.
  A card game's setup ranges, defaults and worst case are served by
  `GET /modes` (`CardGameMode.settings()`) and `GET /modes/{mode}/quote`
  (`worstCase`). The client only renders.
- New write endpoints: add them to `backend/api/openapi.yaml`, and give each a
  `RateLimits` rule or a `RateLimits.EXEMPT` entry with a reason.
  `EndpointCoverageTest` enforces both.
- Realtime events: update `backend/api/realtime.schema.json` if payloads change.
- Wash triggers: add the mode's cases to domain-rules `## Wash triggers`.
- Demo bots (`demo` package): teach them to propose and play it, if bots should.

## 3. Client (`client/src/features/bets`)

- Add a `ModeDef` in `modes.ts` (name, tagline, icon, `custom`/`cardGame`) and
  the `ModeId` in `types.ts`.
- Add a `MODE_INFO` entry in `mode-info.ts` with How it works, 2–3 hand-written
  examples (settings + outcome) and Good to know. **No explanatory text in the
  setup form**: it holds controls, the numbers they change (worst case, buy-in)
  and one-line option states only.
- Ticket: card games keep one fixed play-area height in every phase (widgets straight on the ticket, no felt), overflow
  sideways (never a vertical scroll in the card), use a progress subtitle
  ("Round x / N"), and put secondary info in Details.
- Everything user-facing follows the points language. Run the `copy-reviewer`
  agent on the diff.

## 4. Docs

- `docs/site/reference/domain-rules.md`: the mode's section (current state, not
  history).
- `docs/site/status.md` (what's built), plus `roadmap.md` if it was listed there.

## 5. Verify

Use the `verify-done` skill: backend tests for `bets` (and `EndpointCoverageTest`),
client tests and lint, then play one full game in the browser as two demo users
(propose, join or pick, lock, resolve, check balances and Details).

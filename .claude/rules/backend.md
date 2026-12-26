---
paths:
  - "backend/**"
---

# Backend rules (Spring Boot modular monolith)

- **Packages by feature** under `com.p2picks.app.<feature>`. Mode-only code
  lives in `demo` and `devdata`, switched on by a property that only
  that mode's profile sets. Shared modules stay unaware of it and ask the
  `AppMode` bean only where they must. Architecture: `docs/site/architecture.md`.
- **Schema.** `V1__baseline.sql` plus beta forward migrations (`V2__beta8.sql`,
  `V3__running_totals.sql`, `V4__beta11.sql`, `V5__followers_invites.sql`, `V6__signup_requests.sql`, `V7__share_links.sql`; never edited once deployed); before the beta V1 was edited in place
  (`schema-change` skill). During the beta, production has players: a schema
  change is a forward migration or a reset, as the owner approves. Name constraints
  explicitly (`<table>_<rule>_check`).
- **API contract.** Every served endpoint is in `backend/api/openapi.yaml`,
  and realtime payloads are in `backend/api/realtime.schema.json`.
  `EndpointCoverageTest` fails on drift.
- **Abuse limits.** Every write endpoint needs a `RateLimits` rule or a
  `RateLimits.EXEMPT` entry with a reason. Size limits so a heavy honest user
  never hits them (3–5× headroom over the most a person could do by hand), and
  make them tighter for expensive, other-people-reaching or irreversible
  actions. Every list that can grow pages on the server (cursor, 50 at a time
  for admin). Every limit answers with a clear message and a retry time.
  Numbers: `docs/site/limits-and-events.md`.
- **Visibility.** Never send another player's pick before lock, their pending
  choice, unturned or hole cards, shoe seeds or emails (only the admin's logged player audit shows a
  player's Google email). List endpoints
  return summaries, not member lists.
- **Money math** is integer cents (the shared kernel). Leftover cents go one
  each to winners in a bet-seeded random order.
- **Tests.** Same package as the code. Integration tests extend
  `IntegrationTestSupport` (one shared context, so don't change its
  configuration in a subclass). Run them with the `backend-tests` skill.
- **Copy.** Error messages that reach clients follow the points language.
  Errors are `{code, message}`: `message` is one sentence saying what to do
  next, shown by clients as is (they have no wording of their own). Throw
  `Refusal` (`notFound`, `forbidden`, or the rule's own code) beside the rule
  and return `WriteOutcome` (done or replayed), with no per-service outcome
  enums; read the retry key with `@RetryKey`; a
  429 is `Refusal.tooMany` (message ends "Try again in N …", sets
  Retry-After). After changing `openapi.yaml`, run `npm --prefix client run
  gen:api` (the client's types come from it).

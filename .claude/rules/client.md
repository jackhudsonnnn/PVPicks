---
paths:
  - "client/**"
---

# Client rules (React, TanStack Router/Query)

- **By feature.** Code lives in `client/src/features/<area>`. Other code
  imports a feature only through its `index.ts` (enforced by ESLint
  `no-restricted-imports`). `components/` and `lib/` are shared and never
  import features. Tests sit beside their files and may import any module
  (mock the defining module, not the barrel). A `components/` subfolder only
  appears past about 15 files. In `bets/components`, a mode's views are picked
  only in `mode-views.tsx`, and shared `widgets/` take plain values, bring no
  outer margins (the container owns the gaps) and use theme color names (the
  surface, `.on-paper` or `.on-felt`, sets them). `routes/` are stubs. `routeTree.gen.ts` is
  generated, so don't edit it. Details: `docs/site/frontend.md`.
- **Render, don't decide.** Permissions and outcomes come from the API
  (`viewerCanCall`, `viewerCanOverride`, `viewerCanJoin`, `viewerCanRematch`,
  `actions`, `blockedByReview`, `GET /modes` limits and defaults, the
  `GET /config` form rules (`useFormRules` with `textProblem` /
  `optionsProblem`: never a limit or hint sentence of your own), the
  `/quote` worst case). Never re-derive server rules on the client. Show an
  error's `message` as is (`backendErrorMessage`); no client error maps.
  Response types come from `openapi.yaml` (`npm run gen:api`); hold zod
  schemas to them with `ParsesSpec`. A 401 ends the session in one
  place (the query client's caches and `expireIfUnauthorized`); read the
  signed-in user with `useUser()`. Validate ids with `idSchema`.
- **Request budget.** Never send requests in proportion to other people's
  activity (for example, one call per incoming message). Throttle or batch
  background calls (read markers, polling), so the user's own actions don't
  compete with them for the 120 writes/min backstop. Long lists mount 20 at a
  time (`useClientPages`) or page from the server.
- **Lean forms and cards.** The proposal setup holds only controls, the
  numbers they change (worst case, buy-in) and one-line option states. Mode
  explanations and 2–3 examples go in `MODE_INFO` (`features/bets/mode-info.ts`),
  which opens from the (i) beside the mode name. Card-game tickets keep one
  fixed play-area height in every phase, overflow sideways (never a vertical scroll
  inside the card), show progress in the subtitle ("Round x / N") and put
  secondary info in Details.
- **Settled UI decisions.** No notifications or bell. No ticket counts.
  Tickets open on Active. Table names are at most 14 characters. One
  points figure per member per table, never a total across tables.
- **Copy.** All user-facing text follows the points language (see CLAUDE.md).
- **Checks.** `npm --prefix client test`, `npm --prefix client run lint`,
  `(cd client && npx tsc --noEmit)`. A hook auto-formats edited files with
  Prettier and ESLint `--fix`. Check UI changes in the browser at desktop and
  phone sizes: the iPhone mini (375×812) is the smallest phone that gets the
  full-size look, and the iPhone SE (375×667) must stay usable.
- **Sizes.** Lay out only by the named lines (`sm` `md` `lg` `nav` `xl`
  `split`; JS mirrors in `lib/breakpoints.ts`), never a raw
  px media query. Phones are upright only: `phone-sideways` shows the
  Turn your phone upright cover, so don't lay out for phone landscape. The felt sizes itself by its own height (`FeltTier`:
  full, compact, tight) with the `compact:` and `tight:` variants, never by
  screen height. Table in `docs/site/frontend.md`, "Sizes".

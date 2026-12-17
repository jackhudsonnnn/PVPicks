# Domain & privacy

This is a guide to important invariants, not a claim that every rule has an
implemented service. The detailed [domain rules](/reference/domain-rules)
and current decisions remain the working references.

## Terms

Use these words exactly when talking about people, so "who can see or do
this" is never ambiguous.

| Term | Meaning | Scope |
|---|---|---|
| **Table** (or **group**) | A set of members who bet together, with its own chat, one host, balances and settle-ups. "Table" and "group" are synonyms; the app and code say table. | One table |
| **Member** | Anyone who belongs to a table, the host included. | One table |
| **Peer** | Another member of the same table as you. Peerhood is always tied to a table: "I'm Alex's peer at the Sunday table." Two people can be peers at one table and strangers at another. The table's Peers panel lists them. | One table |
| **Follow** | A one-way link from one account to another. | Account-wide |
| **Friend** | Two accounts that follow each other (a mutual follow). Friendship doesn't depend on any table: friends need not share one, and peers need not be friends. The Friends page lists them. | Account-wide |
| **Host** | The one member with a table's management powers, handed over by the host or, when they go, to the most senior active player. The host is still a peer to the other members. | One table |

Table-scoped rules (picks, balances, settle-ups, chat, removal) are about
peers. Account-scoped rules (invite preferences, follows, blocks, profiles)
are about friends and follows: the "friends" invite preference, for example,
means mutual follows, not people you already share a table with.

## Bets and balances

- Points are integer cents; completed ledger writes must balance to zero.
- `No guess` is not a wager; a sports choice named `Pass` is a real choice.
- A bet is Active while accepting picks, Pending after lock, then Settled or
  Washed. Proposal does not automatically join.
- Who's in a bet is public from the start (owner decision, 2026-11-24);
  Active views must not expose other users' individual choices, only the
  caller's own and aggregate counts. Admin
  accounts cannot use player APIs or participate in bets.
- Winners split the losers' pot; cents that don't divide go one each to
  winners at random. Every mode is fair to everyone in it: no information
  advantage, no edge for the proposer or dealer, neutral ties.
- Points limits are per table: the table's, one the host sets for each member
  and each member's own, all off by default; the lowest applies, against what
  you're down at that table counting open bets. None can go below what's
  already riding. Proposal, pick, card-game join and deal, and lock enforce
  them (domain rules, "Points limits").

Every mode is available over HTTP and in the frontend:
U2Pick, the score modes, the player modes, Next Score, Jackblack and Hold'em, with points
settlement and receipts. When a bet washes, at lock or at resolution, is listed
in the domain rules ("Wash triggers").

## Sports outcomes

- Sports bets resolve from the feed. Canceled, postponed or abandoned games,
  ties without a tie choice, suspensions longer than 48 hours and player props
  for players who did not play wash automatically; a Final settles after a
  short grace period, and an outage never settles anything.
- **The host has the final say.** They're trusted by the table and run
  its settle-ups, so the host may wash a sports bet or set its result,
  without giving a reason, until the table's points are settled, even on bets
  they joined. Overrides apply immediately, are announced in chat and can
  overrule an automatic wash or correct an earlier result. After points
  settlement every result is final.
- Planned, not implemented: a subscriber table's host will have the same powers
  over a Quick Pick copy; the copy then stops following the source table.

## Privacy

The current pick schema stores plaintext; an operator with infrastructure
access can inspect or modify stored data. Player and admin views must enforce
the Active-bet restrictions on the server. Dev bet reads enforce them.

Admins can audit any player, including what they wrote in every table, but
never their picks or participation on bets that haven't locked. Each audit and
search is recorded with the admin who ran it, so access to private messages is
always traceable ([Admin dashboard](/admin#users)). Browser timings sent to
`POST /perf` keep only the matched route, status and duration per minute; the
ids in the paths are discarded and nothing is tied to the account.

## Tables and chat

- A table has **one host** (owner decision, 2026-12-13), who keeps every
  permission. The host hands the role to another active member after a
  confirm; the new host's restrictions are cleared and the old host becomes a
  member. If the host leaves, is frozen or is deleted, the most senior active
  player (earliest joined) takes over.
- The host may remove a member, and any member may leave. Both are blocked
  while any bet is active or pending, or a resolved non-4fun bet awaits points
  settlement; the host can adjust a member's permissions instead. Records and
  receipts remain; chat read positions are retained.
- Table deletion has the same unsettled-bet gate. Members at deletion can find
  their read-only chat archive for 90 days; afterward it is hidden but its
  data remains pending a separate deletion policy. Open receipts continue
  counting toward points down and can still be settled.
- Betting switches affect future proposals and Quick Pick fan-out, not existing
  bets. U2Pick proposal enforces them; fan-out remains planned.
- Enabling Quick Picks enables sharing. Disabling it disconnects incoming and
  outgoing subscriptions; stopping sharing or rotating the code disconnects
  incoming subscriptions. Existing copies remain. Subscription APIs and fan-out
  are not implemented.
- Text/GIF messages from authors blocked by the caller are hidden; bet cards
  and system messages follow their own visibility rules.
- Host-change system messages use subject IDs and resolve the current username
  or `Deleted user` at read time. Older free-text messages have not been
  retroactively repaired.

See the [API behavior notes](/reference/api-notes)
for detailed access and retry semantics.

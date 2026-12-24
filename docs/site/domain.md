# Domain & privacy

This is a guide to important invariants, not a claim that every rule has an
implemented service. The detailed [domain rules](/reference/domain-rules)
and current decisions remain the working references.

## Terms

Use these words exactly when talking about people, so "who can see or do
this" is never ambiguous.

| Term | Meaning | Scope |
|---|---|---|
| **Table** (or **group**) | A set of members who bet together, with its own chat, one host, starting points and standings. "Table" and "group" are synonyms; the app and code say table. | One table |
| **Member** | Anyone who belongs to a table, the host included. | One table |
| **Peer** | Another member of the same table as you. Peerhood is always tied to a table: "I'm Alex's peer at the Sunday table." Two people can be peers at one table and strangers at another. The table's Peers panel lists them. | One table |
| **Follow** | A one-way link from one account to another. | Account-wide |
| **Friend** | Two accounts that follow each other (a mutual follow). Friendship doesn't depend on any table: friends need not share one, and peers need not be friends. The Friends page lists them. | Account-wide |
| **Host** | The one member with a table's management powers, handed over by the host or, when they go, to the most senior active player. The host is still a peer to the other members. | One table |
| **Starting points** | What everyone at a table starts with, set by the host. Your **points** there are the start plus top-ups and results since your last standing, minus what's in play. | One table |
| **Standing** | A record of how far a player ended up or down at a table, made when the host taps **Settle table** (only once points have moved since the last one), or when they leave, are removed or the table is deleted. Everyone at the table can look back at past settles and the tickets each covered. The host it was recorded with ticks **Settled** once they've gone over it with the player. | One table |

Table-scoped rules (picks, points, standings, chat, removal) are about
peers. Account-scoped rules (invite preferences, follows, blocks, profiles)
are about friends and follows: the "friends" invite preference, for example,
means mutual follows, not people you already share a table with.

## Bets and balances

- Points are integer cents; completed ledger writes must balance to zero.
- `No guess` is not a wager; a sports choice named `Pass` is a real choice.
- A bet is Active while accepting picks, and for a pick bet's 10-second
  exit window after them, when the only move left is to leave. It's Pending after
  lock, then Settled or Washed. Proposal does not automatically join.
- Who's in a bet is public from the start (owner decision, 2026-11-24);
  Active views must not expose other users' individual choices, only the
  caller's own and aggregate counts. Admin
  accounts cannot use player APIs or participate in bets.
- Winners split the losers' pot; cents that don't divide go one each to
  winners at random. Every mode is fair to everyone in it: no information
  advantage, no edge for the proposer or dealer, neutral ties.
- Points are per table. Everyone starts at the table's starting points, and
  nobody can risk more than they have free there: proposal, pick, card-game
  join and deal check it, lock doesn't. The host tops up a player who is
  down (never themselves), and Settle table records everyone's standing and
  puts them back at the start (domain rules, "Starting points").

Every mode is available over HTTP and in the frontend:
U2Pick, the score modes, the player modes, Next Score, Jackblack and Hold'em, with
starting points, top-ups and standings. When a bet washes, at lock or at resolution, is listed
in the domain rules ("Wash triggers").

## Sports outcomes

- Sports bets resolve from the feed. Canceled, postponed or abandoned games,
  ties without a tie choice, suspensions longer than 48 hours and player props
  for players who did not play wash automatically; a Final settles after a
  short grace period, and an outage never settles anything.
- **The host has the final say.** They're trusted by the table and run
  its points, so the host may wash a sports bet or set its result, without
  giving a reason, until the result is in a standing, even on bets they
  joined. Overrides apply immediately, are announced in chat and can
  overrule an automatic wash or correct an earlier result. Once one of the
  bet's players has a standing recorded after it, the result is final.

## Privacy

The current pick schema stores plaintext; an operator with infrastructure
access could inspect or modify stored data, so the operator-access policy
(Production, "Operator access") forbids reading hidden picks and cards. Player and admin views must enforce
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
- The host may remove a member, and any member may leave, once nothing that
  person picked, joined or proposed at the table is Active or Pending. Either
  records their standing. Bets, the ledger and standings remain; chat read
  positions are retained.
- Table deletion waits for every Active or Pending bet and records a final
  standing for every member. Members at deletion can find their read-only
  chat archive for 90 days; afterward it is hidden, and a year after
  archiving its chat, read positions, invites and member snapshot are deleted
  (`ArchiveRetention`); its members, bets and points records stay.
- Betting switches affect future proposals, not existing bets.
- Text, GIF and poll messages from authors blocked by the caller are hidden;
  system messages and standings cards follow their own visibility rules.
- Host-change system messages use subject IDs and resolve the current username
  or `Deleted user` at read time. Older free-text messages have not been
  retroactively repaired.

See the [API behavior notes](/reference/api-notes)
for detailed access and retry semantics.

# Blocking at a shared table: audit

2026-12-22. Audit and recommendations only; nothing here changes how the app
behaves yet. Each finding was traced in the code, and the risky ones were run
in dev (The Lock Room: fadequin20 blocked the host, pro; pro blocked
redzoneray84). The dev data was put back afterwards: blocks removed, follows
restored, chat switched back on.

## Your question: someone blocks the host, then the host settles

**Nothing breaks.** The host's Settle points runs as usual. Every receipt it
creates is between one member and the host, so the person who blocked the
host gets a receipt with the host. Tested: fadequin20 ended up down to pro.

- It shows in their Friends → Settle-ups under the host's name. Lookup works
  both ways for people who share a table or a receipt.
- The settlement card shows in their table chat. Settlement and bet cards are
  never hidden by a block.
- They can Settle. The host can still Accept or Reject for 48 hours. Tested:
  pro rejected, and the receipts reopened.
- A rejection can repeat (up to 3 sends a day between them), and open
  receipts keep counting toward their points limit at that table. They also
  hold up deleting their account. See finding 2.
- They still can't leave the table afterwards if any other bet there is open.
  See finding 1.

## What a block does today

- **Social:** deletes follows both ways, cancels requests between the two,
  stops new follows and table adds, and hides them from search.
- **Chat:** the blocker no longer sees the other person's texts, GIFs and
  polls. It's one-way: the blocked person still sees the blocker's.
- **Untouched:** bets, picks, card games, settle-ups, host tools, membership,
  reactions and poll votes. Nobody is removed from a table.

## Fine as is

- **Fairness.** A block doesn't change what anyone sees in a bet or card game:
  picks stay hidden until lock, and seats work the same. Two members who block
  each other never share a receipt, since every receipt is with the host.
- **Host tools still apply to someone who blocked the host:** their points
  limit, turning off their betting or chat, removal, settling. That's right.
  Otherwise blocking the host would be a way to escape the table's rules.
- **A new host can be someone with blocks**, by handover or by seniority. No
  check is needed: they get the same host tools.

## Findings, worst first

### 1. You can't get away from someone you blocked at a shared table

Tested: fadequin20 was refused with "You can't leave while bets here are
active, pending or awaiting points settlement", both before and after the
host's settle, because other people's bets at the table were still open.
Leaving waits for every bet at the table, not just your own. The host's
Remove has the same wait. At a busy table on game day, that wait may never
end. Someone who blocked the host is stuck until the host settles and the
whole table goes quiet.

| Option | For | Against |
| --- | --- | --- |
| **A. Leave once your own bets are done** (and the host's Remove the same) | Other people's bets no longer hold you. Small server change, no schema change | Results that are yours but not yet settled still wait for the host's settle |
| **B. A, plus your own results settle with the host as you leave** | Nobody needs the host to get out. Possible because every receipt is with the host anyway | Needs a per-member "points settled" mark, which is a schema change (beta reset). The host's settle must skip shares already settled |
| C. Keep it | Nothing to build | A block can't end the shared table |

**Recommendation: A now, B at the beta reset.** If you go with the table-only
settle, build B as part of it.

### 2. The host can keep a member's settle-ups open indefinitely

Tested: Settle, then Reject, reopens the receipts. A host can reject every
settle (up to 3 a day) within its 48 hours. Open receipts:
- keep counting toward the member's points limit at that table;
- block account deletion ("you must be square first").

This isn't caused by blocking, but a block is exactly the falling-out where it
happens.

| Option | For | Against |
| --- | --- | --- |
| **A. Table-only settle** (your idea from earlier): the host's Settle table is final, with no Friends-tab step | The whole problem goes away, and settling gets simpler for everyone | The big redesign; needs its own decisions |
| B. Rejected receipts don't hold up account deletion | Leaving the app is always possible; receipts already survive as "Deleted user" | Someone could delete to dodge a settle-up |
| C. A second send of the same receipts can't be rejected; the other side can report it | Ends the back-and-forth | Someone could claim a settle twice |
| D. Keep it; reports handle it | Nothing to build | An admin has to step in for something the app could prevent |

**Recommendation: A if you adopt the table-only settle; otherwise B.**

### 3. Reactions (and poll votes) from someone you blocked still show

Tested: pro reacted 🤡 to fadequin20's message, and fadequin20, who had
blocked pro, saw it. Voter names on polls work the same way. That's a
harassment channel around the block.

| Option | For | Against |
| --- | --- | --- |
| **A. Hide reactions from people you blocked, and their names in poll voter lists** (counts stay the same) | Matches how texts already work; small read-side change | Reaction lists differ per viewer (harmless) |
| B. Keep | Nothing to build | The channel stays open |

**Recommendation: A.**

### 4. The host can't see what someone they blocked says at the host's own table

Tested: pro blocked redzoneray84. pro no longer saw redzoneray84's texts at
his own table, while everyone else still did. The host can still turn off
their chat (tested). The reverse also holds: whoever blocks the host misses
the host's messages, like "settling tonight".

| Option | For | Against |
| --- | --- | --- |
| A. A one-line placeholder for blocked messages ("Message from someone you blocked · Show"), as group chats do | Blockers keep context; the host can moderate | One more line in chat, and the content is a tap away |
| B. The host always sees everything at their own table | Moderation | Overrides the host's own block |
| **C. Keep them hidden** | Simplest; blocking means not seeing them | The host's blind spot stays (but they can turn off that member's chat) |

**Recommendation: C, once finding 1 lets people leave.** If you'd rather keep
context, choose A.

### 5. A bet card can't be attached to a report

Custom-question bets are free text, and bet cards are never hidden by a block
(rightly: they're the game). But a report can attach only a text, GIF or poll.
You can still report the person, just without the bet as evidence.

**Recommendation: let a bet card be attached to a report.** Small change in
`moderation/ReportService` (the kind list) plus the report button on bet cards.

### 6. Blocking doesn't say what happens at shared tables

The block confirm doesn't mention shared tables, so people may expect the
other person to disappear.

**Recommendation:** one line in the confirm when you share tables: "You're
both at 2 tables. Their chat is hidden there; bets and settle-ups go on." The
server sends the count of shared tables, so the client doesn't work it out.

## Leftovers from the dev test

- The Lock Room's points were settled once in dev.
- fadequin20 ↔ pro has one rejected settle in its History.
- Three probe texts and a 🤡 reaction are in The Lock Room chat.

The dev data is disposable; say if you want these cleaned up.

## Decisions for you

1. Leaving at a busy table: A now and B at the reset (recommended), B only,
   or keep.
2. Settle-up hostage: table-only settle (recommended), rejected receipts
   don't hold up deletion, a second send can't be rejected, or keep.
3. Hide reactions and poll voter names from people you blocked: yes
   (recommended) or keep.
4. Blocked messages at your own table: keep hidden (recommended) or a
   one-line placeholder.
5. Reports can attach a bet card: yes (recommended).
6. Shared-tables line in the block confirm: yes (recommended).

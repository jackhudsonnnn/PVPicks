import { Contact, LegalPage } from "./legal-page";
import { OPERATOR } from "./operator";

/** `/privacy`: the Privacy Policy, describing what the app actually stores (draft until legal review). */
export function PrivacyPage() {
  return (
    <LegalPage title="Privacy Policy" updated="December 26, 2026">
      <p>
        This policy explains what P2Picks stores about you, why, and what you can do about it.
        P2Picks is run by {OPERATOR}.
      </p>

      <h2>What P2Picks stores</h2>
      <ul>
        <li>
          <strong>From Google, when you sign in:</strong> your Google account's id and the email
          address Google has verified. Not your name, photo or contacts.
        </li>
        <li>
          <strong>Sign-up requests:</strong> joining needs the admin's approval, so your sign-up
          request (your Google id, verified email, the username you picked and the friend or table
          link you came from, if any) waits for the admin. It's deleted once they let you in or
          decline it, or after 30 days.
        </li>
        <li>
          <strong>What you choose:</strong> your username and avatar color, and when you confirmed
          you're 18 or older and agreed to the Terms.
        </li>
        <li>
          <strong>What you do in the app:</strong> your tables, picks and bets, points records (past
          settles and their tickets, which everyone at the table sees), chat messages, reactions and
          poll votes, your thumbs up or down on bets, follows and blocks, friend and table links you
          make or use, reports and feedback, the bets you type in the bet box, and the suggested
          bets shown to you in Propose with how long each was on screen.
        </li>
        <li>
          <strong>To keep it working and safe:</strong> sign-in cookies, your IP address while
          counting attempts for abuse limits (for up to an hour), and anonymous page timings to find
          slow screens (kept for 7 days). Server logs don't record your IP address or email.
        </li>
      </ul>

      <h2>Cookies</h2>
      <p>
        P2Picks uses only the cookies it needs: one that keeps you signed in, one that protects your
        actions from other websites, and short-lived ones while you sign in with Google. No
        advertising or tracking cookies, and no advertising or analytics trackers.
      </p>

      <h2>How it's used</h2>
      <ul>
        <li>To run the game: tables, picks, points, chat and sports results.</li>
        <li>
          To read the bets you type and, from those readings, to make the bet box read them better.
        </li>
        <li>
          To suggest bets your table is likely to want, from what it has bet on, and to make those
          suggestions better from what was sent and skipped and the thumbs bets get. Each table's
          learned ranking is kept as numbers for that table, with no messages or names.
        </li>
        <li>To sign you in and keep your account secure.</li>
        <li>To enforce the Terms: abuse limits, reports and moderation.</li>
        <li>To understand how P2Picks is used, from counts such as weekly players and bets.</li>
        <li>To contact you if needed about your account.</li>
      </ul>

      <h2>Who sees what</h2>
      <ul>
        <li>
          Other players see your username, avatar color, the tables you share, your messages there,
          and your picks once a pick locks. Picks stay hidden until then.
        </li>
        <li>
          If you let hosts who follow you add you to tables, anyone who follows you sees you in
          their list of players to add, even if you don't follow them back.
        </li>
        <li>Your email is never shown to other players.</li>
        <li>
          Admins can see account details and reports to moderate the app, and the bets typed in the
          bet box, without who typed them, to check how they were read. Every time an admin reads a
          table's chat, that is logged.
        </li>
      </ul>

      <h2>Sharing</h2>
      <p>
        P2Picks doesn't sell your personal data or share it for advertising. It relies on a few
        providers to run: hosting (Amazon Web Services) and Google for sign-in. The sports data
        provider receives no personal data. When you type a bet, its text and the table's games and
        players go through OpenRouter to the AI models that read it (Jev from TypeSafe, DeepSeek,
        and Mistral as a backup), without your name, email or anything else that says who you are.
        DeepSeek and Mistral are used only through providers that don't keep what they're sent. If
        P2Picks is ever transferred to a new operator, your data would move with it and stay covered
        by this policy, and you'd be told in the app first.
      </p>

      <h2>Keeping and deleting</h2>
      <ul>
        <li>
          Sessions end after 30 days without use, and 90 days after you sign in however much you use
          them.
        </li>
        <li>
          Friend links and table invite links are deleted 7 days after they're made, with who used
          them. If someone signs up from one, it's kept until the admin decides, and its 7 days
          start again if they're let in.
        </li>
        <li>
          Deleting your account (Preferences) removes your username, email, Google id, chat
          messages, reactions, poll votes, thumbs on bets, follows, blocks, links you made or used,
          feedback, the bets you typed and the suggested bets shown to you, and signs you out
          everywhere.
        </li>
        <li>
          Points records and settled picks stay, shown as a deleted player, so your friends' tables
          still add up.
        </li>
        <li>The bets you type are kept for 90 days, with any email address in them removed.</li>
        <li>Suggested bets shown to you are kept for 30 days. One you send stays with its bet.</li>
        <li>
          An archived table's chat is deleted a year after the table is archived. Its points records
          stay.
        </li>
        <li>Backups are kept for up to 30 days and are gone for good within 60.</li>
      </ul>

      <h2>Security</h2>
      <p>
        P2Picks uses HTTPS and Google sign-in, so it never stores a password, and it limits who can
        reach its data. [Notice if a breach affects you: to be set in legal review.]
      </p>

      <h2>Your choices</h2>
      <ul>
        <li>Change your username or color in Preferences.</li>
        <li>Delete your account at any time in Preferences.</li>
        <li>
          Ask for a copy of your data, or for a correction, at <Contact />.
        </li>
      </ul>

      <h2>Children</h2>
      <p>P2Picks is for people 18 and older. Accounts found to belong to minors are deleted.</p>

      <h2>Changes</h2>
      <p>If this policy changes in a way that matters, P2Picks will say so in the app first.</p>

      <h2>Contact</h2>
      <p>
        Privacy questions: <Contact />.
      </p>
    </LegalPage>
  );
}

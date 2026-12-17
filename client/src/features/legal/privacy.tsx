import { Contact, LegalPage } from "./legal-page";
import { OPERATOR } from "./operator";

/** `/privacy`: the Privacy Policy, describing what the app actually stores (draft until legal review). */
export function PrivacyPage() {
  return (
    <LegalPage title="Privacy Policy" updated="December 17, 2026">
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
          <strong>What you choose:</strong> your username and avatar color, and when you confirmed
          you're 18 or older and agreed to the Terms.
        </li>
        <li>
          <strong>What you do in the app:</strong> your tables, picks and bets, points records, chat
          messages, reactions and poll votes, follows and blocks, reports and feedback.
        </li>
        <li>
          <strong>To keep it working and safe:</strong> sign-in cookies, your IP address while
          counting attempts for abuse limits (for up to an hour) and in server logs for
          troubleshooting ([log retention: to be set]), and anonymous page timings to find slow
          screens.
        </li>
      </ul>

      <h2>Cookies</h2>
      <p>
        P2Picks uses only the cookies it needs: one that keeps you signed in, one that protects your
        actions from other websites, and short-lived ones while you sign in with Google. No
        advertising or tracking cookies, and no advertising or analytics trackers. The app's fonts
        load from Google Fonts, which sees your IP address.
      </p>

      <h2>How it's used</h2>
      <ul>
        <li>To run the game: tables, picks, points, chat and sports results.</li>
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
        <li>Your email is never shown to other players.</li>
        <li>
          Admins can see account details and reports to moderate the app. Every time an admin reads
          a table's chat, that is logged.
        </li>
      </ul>

      <h2>Sharing</h2>
      <p>
        P2Picks doesn't sell your personal data or share it for advertising. It relies on a few
        providers to run: hosting (Amazon Web Services), Google for sign-in and fonts. The sports
        data provider receives no personal data. If P2Picks is ever transferred to a new operator,
        your data would move with it and stay covered by this policy, and you'd be told in the app
        first.
      </p>

      <h2>Keeping and deleting</h2>
      <ul>
        <li>
          Sessions end after 30 days without use, and 90 days after you sign in however much you use
          them.
        </li>
        <li>
          Deleting your account (Preferences) removes your username, email, Google id, chat
          messages, reactions, votes, follows, blocks and feedback, and signs you out everywhere.
        </li>
        <li>
          Points records and settled picks stay, shown as a deleted player, so your friends' tables
          still add up.
        </li>
        <li>[Retention periods for archived tables and backups: to be set in legal review.]</li>
      </ul>

      <h2>Security</h2>
      <p>
        P2Picks uses HTTPS and Google sign-in, so it never stores a password for players, and it
        limits who can reach its data. [Notice if a breach affects you: to be set in legal review.]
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

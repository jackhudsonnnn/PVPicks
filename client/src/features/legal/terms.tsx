import { Contact, LegalPage } from "./legal-page";
import { OPERATOR } from "./operator";

/** `/terms`: the Terms, in plain language and the points language (draft until legal review). */
export function TermsPage() {
  return (
    <LegalPage title="Terms" updated="December 22, 2026">
      <p>
        P2Picks is a free-to-play game for friend groups: you sit at tables with friends, chat, and
        make picks on sports and other questions for points. These terms are the agreement between
        you and {OPERATOR}, who runs P2Picks. By creating an account you agree to them.
      </p>

      <h2>Who can play</h2>
      <ul>
        <li>You must be 18 or older.</li>
        <li>You sign in with your own Google account. One account per person.</li>
        <li>[Where P2Picks may be used: to be set in legal review.]</li>
      </ul>

      <h2>Points</h2>
      <ul>
        <li>P2Picks is free. There is nothing to buy.</li>
        <li>Points are a scorecard with no cash value. They can't be exchanged for anything.</li>
        <li>
          Being up, down or even at a table, a top-up, Settle table and the Settled box only change
          the points record inside P2Picks.
        </li>
        <li>
          Don't use P2Picks to set up stakes of any kind outside the app. Accounts that do may be
          frozen or deleted.
        </li>
      </ul>

      <h2>Fair play</h2>
      <ul>
        <li>No cheating, scripts or bots, and no second accounts.</li>
        <li>No harassment, hate, threats, spam or offensive usernames.</li>
        <li>
          Don't try to get around the app's limits, see other players' hidden picks, or break the
          service.
        </li>
        <li>
          You can report players and messages. An admin reviews reports and may remove messages,
          give strikes, or freeze or delete accounts that break these terms.
        </li>
      </ul>

      <h2>What you post</h2>
      <p>
        You keep ownership of the messages you post. You let P2Picks show them to the people at your
        tables for as long as they're in the app. Don't post anything you don't have the right to
        share.
      </p>

      <h2>Sports results</h2>
      <p>
        Scores and stats come from an outside data provider. They can be late or wrong. Picks are
        settled from that data, a table's host can correct a result, and some picks are washed (no
        points move) when a result can't be decided.
      </p>

      <h2>The service</h2>
      <p>
        P2Picks is provided as is, without guarantees that it will always be available, error-free
        or unchanged. Features, rules and limits may change. P2Picks may pause or end the service,
        and will try to give notice first. [Limitation of liability: wording to be set in legal
        review.]
      </p>

      <h2>Ending your account</h2>
      <p>
        You can delete your account at any time in Preferences. The Privacy Policy explains what
        deleting removes. An account that breaks these terms may be frozen or deleted.
      </p>

      <h2>Changes to these terms</h2>
      <p>
        If these terms change in a way that matters, P2Picks will say so in the app before the
        change takes effect. Continuing to play after that means you accept the new terms.
      </p>

      <h2>Governing law</h2>
      <p>[Governing law and venue: to be set in legal review.]</p>

      <h2>Contact</h2>
      <p>
        Questions about these terms: <Contact />.
      </p>
    </LegalPage>
  );
}

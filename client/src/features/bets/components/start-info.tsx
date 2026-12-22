import { START_LABELS, type ProposeStart } from "@/features/bets/propose-starts";
import { UNDO_MS } from "@/features/bets/use-suggested-feed";
import { Section } from "./form-parts";

/** A few lines on each tab, the first saying what it's for. */
const ABOUT: Record<ProposeStart, readonly string[]> = {
  "for-you": [
    "Bets picked for this table from what it bets on, ready to send.",
    `Tap the arrow on a ticket to send it to the table. You have ${UNDO_MS / 1000} seconds to undo.`,
    "The chips at the bottom of a ticket change its wager and window before you send it.",
    "The pencil beside the arrow opens the bet's setup, to change anything else first.",
    "League, Game and Mode narrow the list.",
  ],
  type: [
    "Describe a bet in your own words, and it's filled in for you.",
    "You check it on the preview or the mode's setup first.",
    "League, Game and Mode steer how it's read.",
  ],
  all: [
    "Every mode, to set up a bet yourself.",
    "Choose a mode, set it up and send it. The (i) beside a mode's name explains how it works.",
    "A mode this table can't take right now says why.",
  ],
};

/**
 * What the open tab of the Propose sheet is for: the (i) beside "Propose a bet" shows it in place of the list, as a
 * mode's (i) shows its info. Type a bet adds the server's tips (`GET /bet-box`).
 */
export function StartInfo({
  start,
  tips,
}: {
  start: ProposeStart;
  tips: readonly string[] | undefined;
}) {
  return (
    <div className="space-y-6">
      <Section label={START_LABELS[start]}>
        <div className="space-y-2 text-sm text-muted-foreground">
          {ABOUT[start].map((line, i) => (
            <p key={line} className={i === 0 ? "text-foreground" : undefined}>
              {line}
            </p>
          ))}
        </div>
      </Section>
      {start === "type" && tips && tips.length > 0 && (
        <Section label="Tips">
          <ul className="list-disc space-y-1.5 pl-5 text-sm text-muted-foreground">
            {tips.map((tip) => (
              <li key={tip}>{tip}</li>
            ))}
          </ul>
        </Section>
      )}
    </div>
  );
}

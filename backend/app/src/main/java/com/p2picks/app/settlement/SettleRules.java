package com.p2picks.app.settlement;

import com.p2picks.app.settlement.SettlementReceiptService.Line;
import java.math.BigInteger;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Who may settle what, as pure rules (domain rules, "Settle-ups"). A settle closes a chosen set of one pair's open
 * receipts. Seen from the person settling, the selection nets to points they're down (negative) or up (positive).
 * Points have no cash value; a settle only records that the two people consider those receipts closed.
 *
 * <ul>
 *   <li>{@code sent} ("Settle" in the app): the person down settles. Final once {@link #REJECT_WINDOW} passes,
 *       unless the other person rejects it first (which reopens the receipts).
 *   <li>{@code received} ("Mark as settled"): the person up, or either side at a zero net, closes them. Final at
 *       once: it only gives up points owed to them.
 * </ul>
 */
public final class SettleRules {
    public enum Kind {
        SENT, RECEIVED;

        String value() {
            return name().toLowerCase();
        }

        public static Kind of(String value) {
            for (Kind kind : values()) if (kind.value().equals(value)) return kind;
            return null;
        }
    }

    /** How long the other person has to reject a sent settle. */
    static final Duration REJECT_WINDOW = Duration.ofHours(48);
    /** Sent settles between two people (both directions, rejected ones included) in any rolling 24 hours. */
    static final int SENDS_PER_DAY = 3;
    /** Most receipts one settle can close. */
    static final int MAX_LINES = 500;

    private SettleRules() {}

    /** The selection's net from {@code actor}'s side: positive when the other person owes them. */
    static BigInteger net(List<Line> lines, UUID actor) {
        BigInteger net = BigInteger.ZERO;
        for (Line line : lines) {
            BigInteger amount = BigInteger.valueOf(line.amountCents());
            net = net.add(line.payeeId().equals(actor) ? amount : amount.negate());
        }
        return net;
    }

    /** The action a selection takes from its net's sign: the person down settles, up or even marks as settled. */
    static Kind kindFor(int netSignum) {
        return netSignum < 0 ? Kind.SENT : Kind.RECEIVED;
    }

    /** {@link #kindFor} for each side of the net, as the app reads it ({@code actionByNet}). */
    record Actions(String down, String up, String even) {}

    static final Actions ACTIONS =
            new Actions(kindFor(-1).value(), kindFor(1).value(), kindFor(0).value());

    /** Why {@code actor} can't settle {@code selection} this way, or null when they can. */
    static String problem(Kind kind, List<Line> selection, UUID actor) {
        if (selection.isEmpty()) return "Choose at least one receipt.";
        if (kind == kindFor(net(selection, actor).signum())) return null;
        return kind == Kind.SENT ? "You're not down on these receipts. Mark them as settled instead."
                : "You're down on these receipts. Settle them instead.";
    }

    /**
     * Whether the receiver can still reject a settle at {@code now}, or accept it early. Accepting makes it final at
     * once, so friends can start fresh without waiting out the window.
     */
    static boolean rejectable(String kind, OffsetDateTime rejectBy, OffsetDateTime rejectedAt,
            OffsetDateTime acceptedAt, OffsetDateTime now) {
        return kind.equals("sent") && rejectedAt == null && acceptedAt == null && rejectBy != null
                && now.isBefore(rejectBy);
    }
}

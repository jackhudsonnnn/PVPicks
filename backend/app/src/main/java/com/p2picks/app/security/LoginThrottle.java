package com.p2picks.app.security;

import com.p2picks.app.common.Counters;
import com.p2picks.app.common.PostgresText;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Limits sign-in guesses in fixed windows: passwords per account name and per client address, and sign-in codes per
 * player (or unknown name) with a generous per-address backstop. Once a counter reaches its limit, sign-in is refused
 * (429) until the window ends, even with the right password or code.
 *
 * <p>Each attempt is counted before its password or code is checked, in the same atomic step that checks the limit
 * ({@link #attempt}, {@link #attemptCode}), so simultaneous attempts can't all slip past. Once checked, a right one is
 * taken back ({@link #succeeded}: the account's or player's count is cleared and the address's refunded), and so is
 * one that wasn't a guess ({@link #notAGuess}, e.g. a frozen account's right password). Only wrong guesses stay
 * counted, so people who sign in correctly are never slowed down.
 *
 * <p>Counters live in PostgreSQL ({@link Counters}), shared by every instance; a check and its count are one atomic
 * step there. Keys hold a SHA-256 of the name or address, never the plain value.
 */
@Component
class LoginThrottle {
    private static final String CODE_PREFIX = "login-fail:code:";
    private static final String PLAYER_PREFIX = CODE_PREFIX + "player:";
    private static final String NAME_PREFIX = CODE_PREFIX + "name:";
    private static final String ADDRESS_PREFIX = CODE_PREFIX + "address:";
    private static final String DEVICE_PREFIX = "login-fail:device:";
    /** {@code <prefix><player>:<device hash>}, and {@code :all} after it for the device's backstop. */
    private static final String DEVICE_CODE_PREFIX = CODE_PREFIX + "device:";

    private final Counters counters;
    private final int perAccount;
    private final int perAddress;
    private final int codesPerPlayer;
    private final int codesPerAddress;
    private final Duration window;

    LoginThrottle(Counters counters,
            @Value("${pvpicks.login-throttle.per-account:10}") int perAccount,
            @Value("${pvpicks.login-throttle.per-address:50}") int perAddress,
            @Value("${pvpicks.login-throttle.codes-per-player:10}") int codesPerPlayer,
            @Value("${pvpicks.login-throttle.codes-per-address:100}") int codesPerAddress,
            @Value("${pvpicks.login-throttle.window:PT15M}") Duration window) {
        this.counters = counters;
        this.perAccount = perAccount;
        this.perAddress = perAddress;
        this.codesPerPlayer = codesPerPlayer;
        this.codesPerAddress = codesPerAddress;
        this.window = window;
    }

    Duration window() {
        return window;
    }

    /** One sign-in attempt: refused, or counted until it's settled. */
    record Attempt(String subjectKey, String addressKey, boolean refused) {}

    /** Counts a password attempt for the account name and the address, unless either has used up its window. */
    Attempt attempt(String username, String address) {
        return attempt(accountKey(username), perAccount, addressKey(address), perAddress);
    }

    /**
     * Who a code attempt is for: a known player (by id, so a rename doesn't reset their count) or, when the typed
     * username matches nobody, that name, so made-up names can't be tried for free.
     */
    record CodeSubject(UUID player, String name) {
        static CodeSubject of(UUID player) {
            return new CodeSubject(player, null);
        }

        static CodeSubject named(String name) {
            return new CodeSubject(null, PostgresText.trim(name == null ? "" : name).toLowerCase(Locale.ROOT));
        }
    }

    /**
     * Counts a code attempt for this player (or unknown name) and the address backstop, unless either has used up its
     * window. A code is short (4 characters, about 923,000 of them) and must match the named player's own: at 10 wrong
     * codes per player per 15 minutes, an even chance at one player's code takes about 1.3 years, and a one-night
     * party allows about 240 tries (0.03%). That's why codes are LAN-only. Behind Docker Desktop every phone shares
     * one address, so its limit is generous.
     */
    Attempt attemptCode(CodeSubject subject, String address) {
        return attempt(codeKey(subject), codesPerPlayer, codeAddressKey(address), codesPerAddress);
    }

    /**
     * A code attempt for a real player from a device that isn't one of theirs: limited by the player's own budget
     * only. It still counts toward the address, but the address backstop never refuses it, because behind Docker
     * Desktop every phone shares that address: one guest spending it would stop everyone else from signing in. The
     * backstop keeps refusing unknown names ({@link #attemptCode}), which nobody needs.
     */
    Attempt attemptPlayerCode(UUID player, String address) {
        return attempt(codeKey(CodeSubject.of(player)), codesPerPlayer, codeAddressKey(address), Integer.MAX_VALUE);
    }

    /**
     * An attempt from a known device of the account ({@link KnownDevices}): counted on that device's own budget (the
     * same limits, keyed by the device instead of the account name and address), so other people's wrong guesses
     * can't lock it out.
     */
    Attempt attemptFromDevice(String device) {
        String key = DEVICE_PREFIX + sha256(device);
        return attempt(key, perAccount, key + ":all", perAddress);
    }

    /**
     * A code attempt from a known device of the player. Filed under the player, so the admin's lockout list shows it
     * on their row and Unlock clears it.
     */
    Attempt attemptCodeFromDevice(UUID player, String device) {
        String key = DEVICE_CODE_PREFIX + player + ":" + sha256(device);
        return attempt(key, codesPerPlayer, key + ":all", codesPerAddress);
    }

    /** The password or code was right: clears the account's or player's count and refunds the address. */
    void succeeded(Attempt attempt) {
        settle(attempt, true);
    }

    /** The attempt turned out not to be a guess (e.g. a frozen account's right password): refunds both counts. */
    void notAGuess(Attempt attempt) {
        settle(attempt, false);
    }

    /** One wrong-code counter: its count, whether it has reached its limit, and when it resets. */
    record CodeCounter(int wrongCodes, boolean locked, Instant resetsAt) {}

    /** A player's counter, for the admin. */
    record PlayerCounter(UUID player, CodeCounter counter) {}

    record CodeLockouts(int playerLimit, int addressLimit, CodeCounter address, List<PlayerCounter> players) {}

    /** Every player with wrong codes in the current window, and the worst address counter. */
    CodeLockouts codeLockouts() {
        Map<String, CodeCounter> found = new HashMap<>();
        counters.live(CODE_PREFIX).forEach((key, live) -> {
            if (key.startsWith(PLAYER_PREFIX) || key.startsWith(ADDRESS_PREFIX)
                    || (key.startsWith(DEVICE_CODE_PREFIX) && !key.endsWith(":all"))) {
                found.put(key, new CodeCounter(live.count(), live.count() >= codeLimit(key), live.expiresAt()));
            }
        });
        // A player's row is the worst of their own counter and their known devices' (each device has its own budget).
        Map<UUID, CodeCounter> byPlayer = new HashMap<>();
        CodeCounter worstAddress = new CodeCounter(0, false, null);
        for (Map.Entry<String, CodeCounter> entry : found.entrySet()) {
            String key = entry.getKey();
            CodeCounter counter = entry.getValue();
            String id = key.startsWith(PLAYER_PREFIX) ? key.substring(PLAYER_PREFIX.length())
                    : key.startsWith(DEVICE_CODE_PREFIX) && !key.endsWith(":all")
                            ? key.substring(DEVICE_CODE_PREFIX.length()).split(":", 2)[0] : null;
            if (id != null) {
                UUID player;
                try {
                    player = UUID.fromString(id);
                } catch (IllegalArgumentException notOurs) {
                    continue;
                }
                if (counter.wrongCodes() > 0) {
                    byPlayer.merge(player, counter, (one, other) -> one.wrongCodes() >= other.wrongCodes() ? one : other);
                }
            } else if (key.startsWith(ADDRESS_PREFIX) && counter.wrongCodes() > worstAddress.wrongCodes()) {
                worstAddress = counter;
            }
        }
        List<PlayerCounter> players = new ArrayList<>();
        byPlayer.forEach((player, counter) -> players.add(new PlayerCounter(player, counter)));
        players.sort(Comparator.comparing((PlayerCounter p) -> !p.counter().locked())
                .thenComparing(p -> -p.counter().wrongCodes()));
        return new CodeLockouts(codesPerPlayer, codesPerAddress, worstAddress, players);
    }

    /** Forgets every wrong-code counter (players, unknown names and addresses). Returns how many were cleared. */
    int clearCodeLockouts() {
        return counters.clearPrefix(CODE_PREFIX);
    }

    /** Forgets one player's wrong codes, their known devices' included, so they can sign in at once. */
    void clearCodeLockout(UUID player) {
        counters.clear(codeKey(CodeSubject.of(player)));
        counters.clearPrefix(DEVICE_CODE_PREFIX + player + ":");
    }

    private Attempt attempt(String subject, int subjectLimit, String address, int addressLimit) {
        boolean counted = counters.tryHit(subject, subjectLimit, address, addressLimit, window);
        return new Attempt(subject, address, !counted);
    }

    /** Takes a checked attempt back: clears (right) or refunds (not a guess) its subject, and refunds its address. */
    private void settle(Attempt attempt, boolean right) {
        if (attempt.refused()) return;
        if (right) {
            counters.clear(attempt.subjectKey());
        } else {
            counters.refund(attempt.subjectKey());
        }
        counters.refund(attempt.addressKey());
    }

    private int codeLimit(String key) {
        return key.startsWith(ADDRESS_PREFIX) ? codesPerAddress : codesPerPlayer;
    }

    private static String accountKey(String username) {
        // Same normalization as sign-in, so "Alice " and "alice" share one counter.
        return "login-fail:account:" + sha256(PostgresText.trim(username).toLowerCase(Locale.ROOT));
    }

    /** Player keys hold the id in plain (admins list them); names and addresses are hashed like the others. */
    private static String codeKey(CodeSubject subject) {
        return subject.player() != null ? PLAYER_PREFIX + subject.player() : NAME_PREFIX + sha256(subject.name());
    }

    private static String codeAddressKey(String address) {
        return ADDRESS_PREFIX + sha256(address == null ? "" : address);
    }

    private static String addressKey(String address) {
        return "login-fail:address:" + sha256(address == null ? "" : address);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

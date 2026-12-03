package com.p2picks.app.security;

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
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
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
 * <p>Counters live in Redis, shared by every instance. Redis is disposable (ADR 0003), but this throttle doesn't fail
 * open with it: a sign-in code is checked with one fast HMAC, with no slow hash to brake a guesser. While Redis is
 * failing, attempts are counted in this server's memory instead ({@link LocalCounters}), with the same keys and
 * windows; one that can't be counted anywhere is refused. After a Redis error, sign-in skips Redis for
 * {@link #REDIS_RETRY}, so an outage doesn't cost a command timeout per call. A key's Redis and memory counts add up,
 * so attempts counted during an outage still hold after it. Keys hold a SHA-256 of the name or address, never the
 * plain value.
 */
@Component
class LoginThrottle {
    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);
    /**
     * KEYS: subject, address. ARGV: window in ms, the subject's limit, the address's limit. Counts the attempt against
     * both unless either has reached its limit, starting a key's window with its first count. 1 counted, 0 refused.
     */
    private static final RedisScript<Long> ATTEMPT = RedisScript.of("""
            local subject = tonumber(redis.call('GET', KEYS[1]) or '0')
            local address = tonumber(redis.call('GET', KEYS[2]) or '0')
            if subject >= tonumber(ARGV[2]) or address >= tonumber(ARGV[3]) then return 0 end
            for _, key in ipairs(KEYS) do
              if redis.call('INCR', key) == 1 then redis.call('PEXPIRE', key, ARGV[1]) end
            end
            return 1
            """, Long.class);
    /**
     * KEYS: subject, address. ARGV[1]: 1 clears the subject (a right password or code), 0 takes one count back from it.
     * The address always gets its count back. Never creates a key.
     */
    private static final RedisScript<Long> SETTLE = RedisScript.of("""
            local function refund(key)
              if tonumber(redis.call('GET', key) or '0') > 0 then redis.call('DECR', key) end
            end
            if ARGV[1] == '1' then redis.call('DEL', KEYS[1]) else refund(KEYS[1]) end
            refund(KEYS[2])
            return 1
            """, Long.class);

    /** In-memory counters kept at most while Redis is down (about 12 MB when full). */
    static final int LOCAL_CAPACITY = 50_000;
    /** After a Redis error, how long sign-in counts in memory without trying Redis. */
    static final Duration REDIS_RETRY = Duration.ofSeconds(5);

    private static final String CODE_PREFIX = "login-fail:code:";
    private static final String PLAYER_PREFIX = CODE_PREFIX + "player:";
    private static final String NAME_PREFIX = CODE_PREFIX + "name:";
    private static final String ADDRESS_PREFIX = CODE_PREFIX + "address:";
    private static final String DEVICE_PREFIX = "login-fail:device:";
    /** {@code <prefix><player>:<device hash>}, and {@code :all} after it for the device's backstop. */
    private static final String DEVICE_CODE_PREFIX = CODE_PREFIX + "device:";

    private final StringRedisTemplate redis;
    private final int perAccount;
    private final int perAddress;
    private final int codesPerPlayer;
    private final int codesPerAddress;
    private final Duration window;
    private final LocalCounters local;
    private final LongSupplier nanos;
    /** Until when sign-in skips Redis after an error ({@link System#nanoTime} scale). */
    private volatile long redisDownUntil;

    @Autowired
    LoginThrottle(StringRedisTemplate redis,
            @Value("${pvpicks.login-throttle.per-account:10}") int perAccount,
            @Value("${pvpicks.login-throttle.per-address:50}") int perAddress,
            @Value("${pvpicks.login-throttle.codes-per-player:10}") int codesPerPlayer,
            @Value("${pvpicks.login-throttle.codes-per-address:100}") int codesPerAddress,
            @Value("${pvpicks.login-throttle.window:PT15M}") Duration window) {
        this(redis, perAccount, perAddress, codesPerPlayer, codesPerAddress, window,
                new LocalCounters(LOCAL_CAPACITY, System::nanoTime), System::nanoTime);
    }

    LoginThrottle(StringRedisTemplate redis, int perAccount, int perAddress, int codesPerPlayer, int codesPerAddress,
            Duration window, LocalCounters local, LongSupplier nanos) {
        this.redis = redis;
        this.perAccount = perAccount;
        this.perAddress = perAddress;
        this.codesPerPlayer = codesPerPlayer;
        this.codesPerAddress = codesPerAddress;
        this.window = window;
        this.local = local;
        this.nanos = nanos;
        this.redisDownUntil = nanos.getAsLong();
    }

    Duration window() {
        return window;
    }

    /** One sign-in attempt: refused, or counted (in Redis or in memory) until it's settled. */
    record Attempt(String subjectKey, String addressKey, boolean refused, boolean inRedis) {}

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

    /**
     * Every player with wrong codes in the current window, and the worst address counter: from Redis and from this
     * server's outage counters, the higher of the two where both have one. Only this server's while Redis is down.
     */
    CodeLockouts codeLockouts() {
        Map<String, CodeCounter> counters = new HashMap<>();
        Instant now = Instant.now();
        local.liveWindows(CODE_PREFIX).forEach((key, live) -> counters.put(key,
                new CodeCounter(live.count(), live.count() >= codeLimit(key), now.plus(live.remaining()))));
        try (Cursor<String> keys = redis.scan(ScanOptions.scanOptions().match(CODE_PREFIX + "*").count(100).build())) {
            while (keys.hasNext()) {
                String key = keys.next();
                if (!key.startsWith(PLAYER_PREFIX) && !key.startsWith(ADDRESS_PREFIX)
                        && !(key.startsWith(DEVICE_CODE_PREFIX) && !key.endsWith(":all"))) {
                    continue;
                }
                counters.merge(key, counter(key, codeLimit(key)),
                        (one, other) -> one.wrongCodes() >= other.wrongCodes() ? one : other);
            }
        } catch (RuntimeException exception) {
            redisFailed("list", exception);
        }
        // A player's row is the worst of their own counter and their known devices' (each device has its own budget).
        Map<UUID, CodeCounter> byPlayer = new HashMap<>();
        CodeCounter worstAddress = new CodeCounter(0, false, null);
        for (Map.Entry<String, CodeCounter> entry : counters.entrySet()) {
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

    private CodeCounter counter(String key, int limit) {
        String value = redis.opsForValue().get(key);
        int count = value == null ? 0 : Integer.parseInt(value);
        Long ttl = redis.getExpire(key);
        Instant resets = ttl == null || ttl < 0 ? null : Instant.now().plusSeconds(ttl);
        return new CodeCounter(count, count >= limit, resets);
    }

    /**
     * Forgets every wrong-code counter (players, unknown names and addresses). Returns how many were cleared. While
     * Redis is down only this server's are cleared, which is all the throttle checks until it's back.
     */
    int clearCodeLockouts() {
        int cleared = local.removeAll(CODE_PREFIX);
        try (Cursor<String> keys = redis.scan(ScanOptions.scanOptions().match(CODE_PREFIX + "*").count(100).build())) {
            while (keys.hasNext()) {
                if (Boolean.TRUE.equals(redis.delete(keys.next()))) cleared++;
            }
        } catch (RuntimeException exception) {
            redisFailed("clear all", exception);
        }
        return cleared;
    }

    /**
     * Forgets one player's wrong codes, their known devices' included, so they can sign in at once. Tries Redis even
     * while sign-in skips it.
     */
    void clearCodeLockout(UUID player) {
        String key = codeKey(CodeSubject.of(player));
        String devices = DEVICE_CODE_PREFIX + player + ":";
        local.remove(key);
        local.removeAll(devices);
        try {
            redis.delete(key);
            try (Cursor<String> keys = redis.scan(ScanOptions.scanOptions().match(devices + "*").count(100).build())) {
                while (keys.hasNext()) redis.delete(keys.next());
            }
        } catch (RuntimeException exception) {
            redisFailed("unlock", exception);
        }
    }

    /**
     * Counts the attempt in Redis, where the limits are what's left after this server's outage counts; or in memory
     * while Redis is failing or skipped. Any error counts as a Redis failure, so nothing goes uncounted.
     */
    private Attempt attempt(String subject, int subjectLimit, String address, int addressLimit) {
        if (redisDownUntil - nanos.getAsLong() <= 0) {
            int subjectRoom = subjectLimit - local.count(subject);
            int addressRoom = addressLimit - local.count(address);
            if (subjectRoom <= 0 || addressRoom <= 0) return new Attempt(subject, address, true, false);
            try {
                Long counted = redis.execute(ATTEMPT, List.of(subject, address), Long.toString(window.toMillis()),
                        Integer.toString(subjectRoom), Integer.toString(addressRoom));
                return new Attempt(subject, address, !Long.valueOf(1).equals(counted), true);
            } catch (RuntimeException exception) {
                redisFailed("count", exception);
            }
        }
        boolean counted = local.tryCount(subject, subjectLimit, address, addressLimit, window);
        return new Attempt(subject, address, !counted, false);
    }

    /** Takes a checked attempt back: clears (right) or refunds (not a guess) its subject, and refunds its address. */
    private void settle(Attempt attempt, boolean right) {
        if (attempt.refused()) return;
        String subject = attempt.subjectKey();
        if (right) local.remove(subject);
        if (!attempt.inRedis()) {
            if (!right) local.refund(subject);
            local.refund(attempt.addressKey());
            if (!right) return;
        }
        // Counted in Redis, or a right one counted in memory whose subject Redis may still hold from before an outage.
        // While Redis is skipped, a Redis-counted attempt stays counted: that fails closed (a right sign-in may leave
        // its earlier wrong guesses and the address's +1 until the window ends), never open.
        if (redisDownUntil - nanos.getAsLong() > 0) return;
        try {
            if (attempt.inRedis()) {
                redis.execute(SETTLE, List.of(subject, attempt.addressKey()), right ? "1" : "0");
            } else {
                redis.delete(subject);
            }
        } catch (RuntimeException exception) {
            redisFailed("settle", exception);
        }
    }

    private void redisFailed(String action, RuntimeException exception) {
        redisDownUntil = nanos.getAsLong() + REDIS_RETRY.toNanos();
        log.warn("Login throttle: Redis failed to {}; counting on this server for the next {}s: {}", action,
                REDIS_RETRY.toSeconds(), exception.getMessage());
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

package com.p2picks.app.security;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Fixed-window attempt counters in this server's memory: where {@link LoginThrottle} counts while Redis is failing, so
 * sign-in throttling holds through an outage instead of failing open. Same keys and windows as in Redis.
 *
 * <p>{@link #tryCount} checks and counts both of an attempt's keys in one step, so simultaneous attempts can't all pass
 * the check. Bounded at {@code capacity} keys: expired windows are swept when the table fills (at most once a second),
 * and an attempt that needs a new window when there's still no room is refused, so a flood of new names during an
 * outage pauses sign-in instead of opening it. Each address can add only about a window's limit of keys, so filling
 * the table takes hundreds of addresses.
 */
final class LocalCounters {
    private static final long SWEEP_EVERY = Duration.ofSeconds(1).toNanos();

    /** A key's live window: attempts counted so far and when it ends ({@link System#nanoTime} scale). */
    private record Window(int count, long endsAt) {}

    /** A live window as the admin sees it. */
    record Live(int count, Duration remaining) {}

    private final int capacity;
    private final LongSupplier nanos;
    /** Changed only under this object's lock; read without it. */
    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private long lastSweep;

    LocalCounters(int capacity, LongSupplier nanos) {
        this.capacity = capacity;
        this.nanos = nanos;
        this.lastSweep = nanos.getAsLong() - SWEEP_EVERY;
    }

    /**
     * Counts an attempt against both keys unless either has reached its limit, or a key needs a new window and there's
     * no room for it. True when counted; false when refused, with nothing counted. A window starts with its first count.
     */
    synchronized boolean tryCount(String subject, int subjectLimit, String address, int addressLimit,
            Duration window) {
        long now = nanos.getAsLong();
        Window one = live(windows.get(subject), now);
        Window two = live(windows.get(address), now);
        if (one != null && one.count() >= subjectLimit || two != null && two.count() >= addressLimit) return false;
        int fresh = (one == null ? 1 : 0) + (two == null ? 1 : 0);
        if (fresh > 0 && !room(fresh, now)) return false;
        windows.put(subject, next(one, now, window));
        windows.put(address, next(two, now, window));
        return true;
    }

    /** Attempts in the key's current window (0 without one). */
    int count(String key) {
        Window window = live(windows.get(key), nanos.getAsLong());
        return window == null ? 0 : window.count();
    }

    /** Takes one count back from the key's window, if it has one: the attempt turned out not to be a guess. */
    synchronized void refund(String key) {
        Window window = live(windows.get(key), nanos.getAsLong());
        if (window != null && window.count() > 0) windows.put(key, new Window(window.count() - 1, window.endsAt()));
    }

    synchronized void remove(String key) {
        windows.remove(key);
    }

    /** Forgets every key starting with the prefix. Returns how many live windows were cleared. */
    synchronized int removeAll(String prefix) {
        long now = nanos.getAsLong();
        int[] cleared = {0};
        windows.entrySet().removeIf(entry -> {
            if (!entry.getKey().startsWith(prefix)) return false;
            if (live(entry.getValue(), now) != null) cleared[0]++;
            return true;
        });
        return cleared[0];
    }

    /** The live windows of keys starting with the prefix. */
    Map<String, Live> liveWindows(String prefix) {
        long now = nanos.getAsLong();
        Map<String, Live> live = new LinkedHashMap<>();
        windows.forEach((key, window) -> {
            if (key.startsWith(prefix) && live(window, now) != null) {
                live.put(key, new Live(window.count(), Duration.ofNanos(window.endsAt() - now)));
            }
        });
        return live;
    }

    /** Whether {@code fresh} new windows fit, after sweeping ended ones if the table is full. */
    private boolean room(int fresh, long now) {
        if (windows.size() + fresh <= capacity) return true;
        if (now - lastSweep >= SWEEP_EVERY) {
            lastSweep = now;
            windows.values().removeIf(window -> live(window, now) == null);
        }
        return windows.size() + fresh <= capacity;
    }

    private static Window next(Window current, long now, Duration window) {
        return current == null ? new Window(1, now + window.toNanos())
                : new Window(current.count() + 1, current.endsAt());
    }

    private static Window live(Window window, long now) {
        return window != null && window.endsAt() - now > 0 ? window : null;
    }
}

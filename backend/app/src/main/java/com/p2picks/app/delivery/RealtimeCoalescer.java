package com.p2picks.app.delivery;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Bounds realtime fan-out per table feed (docs/site/adr/0006-realtime-fan-out.md). The first invalidation for a
 * table's bets, chat or view goes out at once; later ones within {@link #WINDOW} fold into one that goes out when
 * the window ends, and that send opens the next window. So each feed reaches its viewers at most about once a
 * second however fast its members post, and nobody waits more than a window for the latest change.
 *
 * <p>Every viewer refetches over HTTP on each invalidation, so without this one person chatting in a 500-member
 * table set off 500 refetches per message. Windows are per instance and in memory: a restart drops at most one
 * pending invalidation, which clients cover by refetching on reconnect.
 */
@Component
class RealtimeCoalescer {
    static final Duration WINDOW = Duration.ofSeconds(1);
    private static final Logger log = LoggerFactory.getLogger(RealtimeCoalescer.class);

    /** Runs a task after a delay; a manual one in tests. */
    interface Timer {
        void after(Duration delay, Runnable task);
    }

    private record Key(UUID tableId, RealtimeGateway.TableFeed feed) {}

    private static final class Window {
        Invalidation pending;
    }

    private final Timer timer;
    private final ScheduledExecutorService executor;
    private final Map<Key, Window> windows = new HashMap<>();

    @Autowired
    RealtimeCoalescer() {
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "realtime-coalescer");
            thread.setDaemon(true);
            return thread;
        });
        this.timer = (delay, task) -> executor.schedule(task, delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    RealtimeCoalescer(Timer timer) {
        this.executor = null;
        this.timer = timer;
    }

    @PreDestroy
    void stop() {
        if (executor != null) executor.shutdownNow();
    }

    /** Sends now if the feed's window is closed, else folds the invalidation into the one sent when it ends. */
    void submit(UUID tableId, RealtimeGateway.TableFeed feed, Invalidation invalidation, Consumer<Invalidation> send) {
        Key key = new Key(tableId, feed);
        synchronized (windows) {
            Window open = windows.get(key);
            if (open != null) {
                open.pending = merge(open.pending, invalidation);
                return;
            }
            windows.put(key, new Window());
        }
        deliver(send, invalidation);
        timer.after(WINDOW, () -> close(key, send));
    }

    private void close(Key key, Consumer<Invalidation> send) {
        Invalidation pending;
        synchronized (windows) {
            Window window = windows.get(key);
            pending = window.pending;
            if (pending == null) {
                windows.remove(key);
                return;
            }
            window.pending = null;
        }
        deliver(send, pending);
        timer.after(WINDOW, () -> close(key, send));
    }

    private static void deliver(Consumer<Invalidation> send, Invalidation invalidation) {
        try {
            send.accept(invalidation);
        } catch (RuntimeException exception) {
            // Best effort, like every delivery: a failed send must not leave the window open forever.
            log.warn("Skipped a realtime invalidation", exception);
        }
    }

    /**
     * What one invalidation must say to cover both. The same change keeps the later one; changes to two different
     * bets become "bets changed" for the table, which tells clients to refetch the table's bets as a whole.
     */
    static Invalidation merge(Invalidation earlier, Invalidation later) {
        if (earlier == null) return later;
        if (earlier.type().equals(later.type()) && Objects.equals(earlier.resourceId(), later.resourceId())) {
            return later;
        }
        String type = later.type().equals(Invalidation.BET_CHANGED) || later.type().equals(Invalidation.BETS_CHANGED)
                ? Invalidation.BETS_CHANGED : later.type();
        return new Invalidation(later.eventId(), type, later.schemaVersion(), later.occurredAt(), later.tableId(),
                null, null);
    }

    /** Open windows, for tests. */
    int open() {
        synchronized (windows) {
            return windows.size();
        }
    }
}

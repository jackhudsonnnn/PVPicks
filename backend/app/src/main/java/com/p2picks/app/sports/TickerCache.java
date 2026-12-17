package com.p2picks.app.sports;

import com.p2picks.app.common.CommittedEvent;
import com.p2picks.app.common.OutboxEvent;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Caches the ticker in this server's memory. Every signed-in client refetches it on each {@code ticker.changed}
 * invalidation, so without a cache one feed change becomes one identical query per connected client.
 *
 * <p>The entry belongs to a generation that moves on with every committed games change, which every instance hears
 * ({@link CommittedEvent}) before its clients are told to refetch, so a refetch never gets the previous ticker. An
 * entry read while a change committed is stored under the old generation and never served. The short TTL covers what
 * changes with time alone: feed freshness (the 503) and the New York date.
 */
@Component
class TickerCache {
    private record Entry(long generation, Optional<List<TickerService.TickerGame>> games, long expiresAt) {}

    private final TickerService ticker;
    private final long ttlNanos;
    private final AtomicLong generation = new AtomicLong();
    private volatile Entry entry;

    TickerCache(TickerService ticker, @Value("${pvpicks.sports.ticker-cache-ttl:PT5S}") Duration ttl) {
        this.ticker = ticker;
        this.ttlNanos = ttl.toNanos();
    }

    Optional<List<TickerService.TickerGame>> ticker() {
        long current = generation.get();
        long now = System.nanoTime();
        Entry cached = entry;
        if (cached != null && cached.generation() == current && cached.expiresAt() - now > 0) return cached.games();
        Optional<List<TickerService.TickerGame>> fresh = ticker.ticker();
        entry = new Entry(current, fresh, now + ttlNanos);
        return fresh;
    }

    @EventListener
    void on(CommittedEvent event) {
        if (OutboxEvent.SPORTS_GAMES_CHANGED.eventType().equals(event.eventType())) invalidate();
    }

    /** Drops the cached ticker (a games change, or a test's raw write). */
    void invalidate() {
        generation.incrementAndGet();
    }
}

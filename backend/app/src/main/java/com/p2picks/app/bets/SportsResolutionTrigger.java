package com.p2picks.app.bets;

import com.p2picks.app.common.CommittedEvent;
import com.p2picks.app.common.JobLeases;
import com.p2picks.app.common.OutboxEvent;
import jakarta.annotation.PreDestroy;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Resolves a game's Pending sports bets as soon as its data changes ({@code sports.game.changed}), so a decided bet
 * settles seconds after the feed shows it rather than at the next sweep. Every instance hears the event; only the one
 * holding the sweep's lease acts, so the work runs once. It runs off the realtime listener's thread, one game at a
 * time, and a game that changes again while queued is resolved once.
 */
@Component
@ConditionalOnProperty(name = "pvpicks.bet-lock-worker.enabled", havingValue = "true")
class SportsResolutionTrigger {
    private static final Logger log = LoggerFactory.getLogger(SportsResolutionTrigger.class);

    private final SportsResolutionWorker worker;
    private final JobLeases leases;
    private final ExecutorService executor;
    private final Set<String> queued = ConcurrentHashMap.newKeySet();

    @Autowired
    SportsResolutionTrigger(SportsResolutionWorker worker, JobLeases leases) {
        this(worker, leases, Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "sports-resolution");
            thread.setDaemon(true);
            return thread;
        }));
    }

    SportsResolutionTrigger(SportsResolutionWorker worker, JobLeases leases, ExecutorService executor) {
        this.worker = worker;
        this.leases = leases;
        this.executor = executor;
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    @EventListener
    void on(CommittedEvent event) {
        if (!OutboxEvent.SPORTS_GAME_CHANGED.eventType().equals(event.eventType())) return;
        String gameId = event.payload().path("gameId").asText("");
        if (gameId.isEmpty() || !queued.add(gameId)) return;
        try {
            executor.execute(() -> run(gameId));
        } catch (RuntimeException exception) {
            // Shutting down: the next instance's sweep picks the game's bets up.
            queued.remove(gameId);
        }
    }

    private void run(String gameId) {
        // Taken off the queue first, so a change that lands during this run queues the game again.
        queued.remove(gameId);
        try {
            if (leases.holds(BetLockScheduling.SPORTS_RESOLUTION)) worker.resolveGame(gameId);
        } catch (RuntimeException exception) {
            log.warn("Could not resolve the bets on game {}; the sweep will retry", gameId, exception);
        }
    }
}

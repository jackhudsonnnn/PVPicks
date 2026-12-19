package com.p2picks.app.bets;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.common.CommittedEvent;
import com.p2picks.app.common.JobLeases;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A game change resolves that game's bets once, off the listener's thread, on the sweep's lease holder only. */
class SportsResolutionTriggerTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Holds submitted tasks until {@link #runAll}, like a busy worker thread. */
    private static final class HeldExecutor extends AbstractExecutorService {
        final List<Runnable> tasks = new ArrayList<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        void runAll() {
            List<Runnable> due = new ArrayList<>(tasks);
            tasks.clear();
            due.forEach(Runnable::run);
        }

        @Override public void shutdown() {}
        @Override public List<Runnable> shutdownNow() { return List.of(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }

    private final SportsResolutionWorker worker = mock(SportsResolutionWorker.class);
    private final JobLeases leases = mock(JobLeases.class);
    private final HeldExecutor executor = new HeldExecutor();
    private SportsResolutionTrigger trigger;

    @BeforeEach
    void setUp() {
        trigger = new SportsResolutionTrigger(worker, leases, executor);
        when(leases.holds(BetLockScheduling.SPORTS_RESOLUTION)).thenReturn(true);
    }

    private static CommittedEvent event(String type, Map<String, ?> payload) {
        return new CommittedEvent(JSON.valueToTree(Map.of("eventType", type, "payload", payload)));
    }

    private static CommittedEvent changed(String gameId) {
        return event("sports.game.changed.v1", Map.of("gameId", gameId));
    }

    @Test
    void aGameChangeResolvesThatGamesBetsOffTheListenerThread() {
        trigger.on(changed("NBA-1"));
        verify(worker, never()).resolveGame(anyString());
        executor.runAll();
        verify(worker).resolveGame("NBA-1");
    }

    @Test
    void changesWhileQueuedResolveOnceAndALaterChangeQueuesAgain() {
        trigger.on(changed("NBA-1"));
        trigger.on(changed("NBA-1"));
        trigger.on(changed("NBA-2"));
        executor.runAll();
        verify(worker, times(1)).resolveGame("NBA-1");
        verify(worker, times(1)).resolveGame("NBA-2");
        trigger.on(changed("NBA-1"));
        executor.runAll();
        verify(worker, times(2)).resolveGame("NBA-1");
    }

    @Test
    void onlyTheSweepsLeaseHolderResolves() {
        when(leases.holds(BetLockScheduling.SPORTS_RESOLUTION)).thenReturn(false);
        trigger.on(changed("NBA-1"));
        executor.runAll();
        verify(worker, never()).resolveGame(anyString());
    }

    @Test
    void otherEventsAndAFailedRunLeaveTheSweepToRetry() {
        trigger.on(event("sports.games.changed.v1", Map.of("league", "NBA", "changed", 1)));
        trigger.on(event("sports.game.changed.v1", Map.of()));
        executor.runAll();
        verify(worker, never()).resolveGame(anyString());

        doThrow(new IllegalStateException("database down")).when(worker).resolveGame("NBA-1");
        trigger.on(changed("NBA-1"));
        executor.runAll();
        trigger.on(changed("NBA-1"));
        executor.runAll();
        verify(worker, times(2)).resolveGame("NBA-1");
    }
}

package com.p2picks.app.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A table feed reaches its viewers at most about once a window, and the latest change is never lost. */
class RealtimeCoalescerTest {
    private static final UUID TABLE = UUID.randomUUID();
    private final Deque<Runnable> due = new ArrayDeque<>();
    private final RealtimeCoalescer coalescer = new RealtimeCoalescer((Duration delay, Runnable task) -> due.add(task));
    private final List<Invalidation> sent = new ArrayList<>();

    private static Invalidation chat() {
        return Invalidation.of(UUID.randomUUID(), Invalidation.CHAT_CHANGED, "2026-12-05T12:00:00Z", TABLE, null);
    }

    private static Invalidation bet(UUID bet) {
        return Invalidation.of(UUID.randomUUID(), Invalidation.BET_CHANGED, "2026-12-05T12:00:00Z", TABLE, bet);
    }

    private void submit(RealtimeGateway.TableFeed feed, Invalidation invalidation) {
        coalescer.submit(TABLE, feed, invalidation, sent::add);
    }

    /** Ends the current window. */
    private void tick() {
        due.removeFirst().run();
    }

    @Test
    void aBurstSendsTheFirstAtOnceAndOneMoreWhenTheWindowEnds() {
        List<Invalidation> burst = new ArrayList<>();
        for (int i = 0; i < 50; i++) burst.add(chat());
        burst.forEach(invalidation -> submit(RealtimeGateway.TableFeed.CHAT, invalidation));
        assertThat(sent).containsExactly(burst.getFirst());

        tick();
        assertThat(sent).containsExactly(burst.getFirst(), burst.getLast());
        tick();
        assertThat(sent).hasSize(2);
        assertThat(due).isEmpty();
        assertThat(coalescer.open()).isZero();
    }

    @Test
    void aQuietFeedSendsEachChangeAtOnce() {
        Invalidation first = chat();
        submit(RealtimeGateway.TableFeed.CHAT, first);
        tick();
        Invalidation second = chat();
        submit(RealtimeGateway.TableFeed.CHAT, second);
        assertThat(sent).containsExactly(first, second);
    }

    @Test
    void feedsAndTablesHaveTheirOwnWindows() {
        submit(RealtimeGateway.TableFeed.CHAT, chat());
        submit(RealtimeGateway.TableFeed.BETS, bet(UUID.randomUUID()));
        coalescer.submit(UUID.randomUUID(), RealtimeGateway.TableFeed.CHAT, chat(), sent::add);
        assertThat(sent).hasSize(3);
    }

    @Test
    void changesToDifferentBetsBecomeOneTableWideChange() {
        UUID bet = UUID.randomUUID();
        submit(RealtimeGateway.TableFeed.BETS, bet(bet));
        Invalidation again = bet(bet);
        submit(RealtimeGateway.TableFeed.BETS, again);
        tick();
        assertThat(sent.getLast()).as("the same bet twice stays that bet").isEqualTo(again);

        submit(RealtimeGateway.TableFeed.BETS, bet(UUID.randomUUID()));
        Invalidation other = bet(UUID.randomUUID());
        submit(RealtimeGateway.TableFeed.BETS, other);
        tick();
        assertThat(sent.getLast().type()).isEqualTo(Invalidation.BETS_CHANGED);
        assertThat(sent.getLast().resourceId()).isNull();
        assertThat(sent.getLast().tableId()).isEqualTo(TABLE);
        assertThat(sent.getLast().eventId()).isEqualTo(other.eventId());
    }

    @Test
    void aFailedSendStillClosesTheWindow() {
        coalescer.submit(TABLE, RealtimeGateway.TableFeed.CHAT, chat(), ignored -> {
            throw new IllegalStateException("socket gone");
        });
        tick();
        assertThat(coalescer.open()).isZero();
    }
}

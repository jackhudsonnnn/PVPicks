package com.p2picks.app.bets;

import com.p2picks.app.common.JobLeases;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "pvpicks.bet-lock-worker.enabled", havingValue = "true")
@EnableScheduling
class BetLockScheduling {
    /** The sports sweep's lease; its holder also resolves on game changes ({@link SportsResolutionTrigger}). */
    static final String SPORTS_RESOLUTION = "bets.sports-resolution";

    private final BetLockWorker worker;
    private final SportsResolutionWorker sports;
    private final U2PickExpiry u2pickExpiry;
    private final CardGameWorker cardGames;
    private final JobLeases leases;

    BetLockScheduling(BetLockWorker worker, SportsResolutionWorker sports, U2PickExpiry u2pickExpiry,
            CardGameWorker cardGames, JobLeases leases) {
        this.worker = worker;
        this.sports = sports;
        this.u2pickExpiry = u2pickExpiry;
        this.cardGames = cardGames;
        this.leases = leases;
    }

    // Card-game turns and locks run on every instance: they're due within seconds, each bet is locked while it's
    // handled, and a lease would cost a write per tick. The two sweeps below scan every Pending bet, so they run on
    // one instance (JobLeases).

    /** Card game turns (Jackblack, Hold'em) time out in seconds, so check every second. */
    @Scheduled(fixedDelay = 1000, initialDelay = 1000)
    void cardGames() {
        cardGames.poll();
    }

    @Scheduled(fixedDelay = 5000)
    void poll() {
        worker.poll();
    }

    /**
     * Game changes resolve their bets at once ({@link SportsResolutionTrigger}); this sweep catches results that come
     * due with time (the grace period after Final, a long suspension) and any change event that was missed.
     */
    @Scheduled(fixedDelay = 120_000, initialDelay = 10_000)
    void resolveSports() {
        leases.runOncePer(SPORTS_RESOLUTION, Duration.ofMinutes(2), sports::poll);
    }

    /** Uncalled U2Pick bets wash after seven days; checking every ten minutes is plenty. */
    @Scheduled(fixedDelay = 600_000, initialDelay = 60_000)
    void expireU2Picks() {
        leases.runOncePer("bets.u2pick-expiry", Duration.ofMinutes(10), u2pickExpiry::poll);
    }
}

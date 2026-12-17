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

    /** Sports results only change when the feed does (about once a minute), so check less often. */
    @Scheduled(fixedDelay = 30000, initialDelay = 10000)
    void resolveSports() {
        leases.runOncePer("bets.sports-resolution", Duration.ofSeconds(30), sports::poll);
    }

    /** Uncalled U2Pick bets wash after seven days; checking every ten minutes is plenty. */
    @Scheduled(fixedDelay = 600_000, initialDelay = 60_000)
    void expireU2Picks() {
        leases.runOncePer("bets.u2pick-expiry", Duration.ofMinutes(10), u2pickExpiry::poll);
    }
}

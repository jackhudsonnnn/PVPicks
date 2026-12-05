package com.p2picks.app.sports;

import com.p2picks.app.common.JobLeases;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
class SportsConfiguration {
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * Polls BallDontLie only when an API key is configured; without one the ticker reports unavailable. The request
     * budget is per account, so each poll runs on one instance, at most once per interval across all of them.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("!'${pvpicks.sports.balldontlie.api-key:}'.isBlank()")
    @EnableScheduling
    static class PollScheduling {
        private static final Logger log = LoggerFactory.getLogger(PollScheduling.class);
        private final GamePoller poller;
        private final StatsPoller stats;
        private final JobLeases leases;
        private final Duration statsInterval;
        private final Duration pollInterval;

        PollScheduling(GamePoller poller, StatsPoller stats, JobLeases leases,
                       @Value("${pvpicks.sports.stats.interval:PT20S}") Duration statsInterval,
                       @Value("${pvpicks.sports.poll-interval:PT60S}") Duration pollInterval) {
            this.poller = poller;
            this.stats = stats;
            this.leases = leases;
            this.statsInterval = statsInterval;
            this.pollInterval = pollInterval;
        }

        /** One player-data request per run, so the interval is the player-data request budget. */
        @Scheduled(fixedDelayString = "${pvpicks.sports.stats.interval:PT20S}", initialDelayString = "PT15S")
        void pollStats() {
            try {
                leases.runOncePer("sports.stats", statsInterval, stats::runOnce);
            } catch (RuntimeException exception) {
                log.warn("Player stats poll failed", exception);
            }
        }

        @Scheduled(fixedDelayString = "${pvpicks.sports.poll-interval:PT60S}")
        void poll() {
            try {
                leases.runOncePer("sports.games", pollInterval, poller::poll);
            } catch (RuntimeException exception) {
                log.warn("Sports feed poll failed", exception);
            }
        }
    }
}

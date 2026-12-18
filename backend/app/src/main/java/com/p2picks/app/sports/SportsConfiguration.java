package com.p2picks.app.sports;

import com.p2picks.app.common.JobLeases;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
     * Runs the feed scheduler only when an API key is configured; without one the ticker reports unavailable. The
     * request budget is per account, so each round runs on one instance, at most once per tick across all of them.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("!'${pvpicks.sports.balldontlie.api-key:}'.isBlank()")
    @EnableScheduling
    static class FeedScheduling {
        static final Duration TICK = Duration.ofSeconds(2);
        /** How long a round may hold the lease: well past a slow round (a few provider timeouts). */
        static final Duration LONGEST_ROUND = Duration.ofSeconds(30);
        private static final Logger log = LoggerFactory.getLogger(FeedScheduling.class);
        private final FeedScheduler scheduler;
        private final JobLeases leases;

        FeedScheduling(FeedScheduler scheduler, JobLeases leases) {
            this.scheduler = scheduler;
            this.leases = leases;
        }

        @Scheduled(fixedDelayString = "PT2S", initialDelayString = "PT5S")
        void tick() {
            try {
                leases.runOncePer("sports.feed", TICK, LONGEST_ROUND, scheduler::tick);
            } catch (RuntimeException exception) {
                log.warn("Sports feed round failed", exception);
            }
        }
    }
}

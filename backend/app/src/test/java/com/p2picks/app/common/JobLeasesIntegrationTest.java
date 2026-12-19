package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A leased job runs on one instance at most once per interval; the holder keeps it, and another instance takes over
 * only once the holder has missed a whole interval. A job that may run long holds the lease for the whole run.
 */
class JobLeasesIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private JobLeases leases;

    private static String job() {
        return "test." + UUID.randomUUID();
    }

    @Test
    void onlyTheFirstTakerRunsWithinTheInterval() {
        String job = job();
        AtomicInteger runs = new AtomicInteger();
        for (int tick = 0; tick < 3; tick++) leases.runOncePer(job, Duration.ofMinutes(1), runs::incrementAndGet);
        assertThat(runs).hasValue(1);
        // Held for the whole interval, not released after the run: no instance ticking just after can run it.
        assertThat(leases.take(job, Duration.ofMinutes(1), "another")).isFalse();
    }

    @Test
    void theHolderIsTheInstanceThatTookTheLeaseLast() {
        String job = job();
        assertThat(leases.holds(job, "a")).as("nobody has taken it yet").isFalse();
        assertThat(leases.take(job, Duration.ofMinutes(1), "a")).isTrue();
        assertThat(leases.holds(job, "a")).isTrue();
        assertThat(leases.holds(job, "b")).isFalse();
        expire(job, "1 second");
        assertThat(leases.holds(job, "a")).as("still the holder between runs").isTrue();
        expire(job, "61 seconds");
        assertThat(leases.take(job, Duration.ofMinutes(1), "b")).isTrue();
        assertThat(leases.holds(job, "a")).isFalse();
        assertThat(leases.holds(job, "b")).isTrue();
    }

    private void expire(String job, String by) {
        jdbc.update("UPDATE job_leases SET leased_until = now() - interval '" + by + "' WHERE job = ?", job);
    }

    @Test
    void theHolderRenewsALapsedLeaseAheadOfOtherInstances() {
        String job = job();
        Duration minute = Duration.ofMinutes(1);
        assertThat(leases.take(job, minute, "a")).isTrue();
        expire(job, "1 second");
        assertThat(leases.take(job, minute, "b")).isFalse();
        assertThat(leases.take(job, minute, "a")).isTrue();
        assertThat(jdbc.queryForObject(
                "SELECT leased_until > now() + interval '50 seconds' FROM job_leases WHERE job = ?", Boolean.class, job))
                .isTrue();
    }

    @Test
    void anotherInstanceTakesOverOnceTheHolderMissesAWholeInterval() {
        String job = job();
        Duration minute = Duration.ofMinutes(1);
        assertThat(leases.take(job, minute, "a")).isTrue();
        expire(job, "61 seconds");
        assertThat(leases.take(job, minute, "b")).isTrue();
        assertThat(leases.take(job, minute, "a")).isFalse();
        assertThat(jdbc.queryForObject("SELECT leased_by FROM job_leases WHERE job = ?", String.class, job))
                .isEqualTo("b");
    }

    private boolean leasedFor(String job, String atLeast, String atMost) {
        return jdbc.queryForObject("""
                SELECT leased_until BETWEEN now() + interval '%s' AND now() + interval '%s' FROM job_leases WHERE job = ?
                """.formatted(atLeast, atMost), Boolean.class, job);
    }

    @Test
    void aLongRunKeepsTheLeaseUntilItEndsThenHoldsItForOneInterval() {
        String job = job();
        Duration every = Duration.ofSeconds(2);
        Duration longest = Duration.ofSeconds(30);
        AtomicInteger others = new AtomicInteger();
        leases.runOncePer(job, every, longest, () -> {
            // Mid-run, past one interval: the lease still covers the run, so no other instance can start one.
            assertThat(leasedFor(job, "20 seconds", "30 seconds")).isTrue();
            leases.runOncePer(job, every, longest, others::incrementAndGet, "b");
        }, "a");
        assertThat(others).hasValue(0);
        assertThat(leasedFor(job, "1 second", "2 seconds")).isTrue();
        assertThat(leases.take(job, every, "b")).isFalse();
    }

    @Test
    void aHungRunIsTakenOverOnceItsLongestHoldAndAFurtherIntervalHavePassed() {
        String job = job();
        Duration every = Duration.ofSeconds(2);
        Duration longest = Duration.ofSeconds(30);
        assertThat(leases.take(job, longest, every, "a")).isTrue();
        expire(job, "1 second");
        assertThat(leases.take(job, longest, every, "b")).isFalse();
        expire(job, "3 seconds");
        assertThat(leases.take(job, longest, every, "b")).isTrue();
    }

    @Test
    void jobsHaveTheirOwnLeases() {
        assertThat(leases.take(job(), Duration.ofMinutes(1))).isTrue();
        assertThat(leases.take(job(), Duration.ofMinutes(1))).isTrue();
    }
}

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
 * only once the holder has missed a whole interval.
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

    @Test
    void jobsHaveTheirOwnLeases() {
        assertThat(leases.take(job(), Duration.ofMinutes(1))).isTrue();
        assertThat(leases.take(job(), Duration.ofMinutes(1))).isTrue();
    }
}

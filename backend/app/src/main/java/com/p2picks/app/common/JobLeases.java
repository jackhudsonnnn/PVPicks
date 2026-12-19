package com.p2picks.app.common;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Runs a background job on one instance, at most once per interval across every instance
 * (docs/site/performance.md, "Background jobs"). Every instance schedules the job; each tick tries to take the
 * job's lease in {@code job_leases} until {@code now() + every}, and only the one that takes it runs. The lease is
 * kept for the whole interval, not released after the run, so two instances ticking a moment apart can't both run
 * it.
 *
 * <p>The lease is sticky: its holder renews it as soon as it runs out, and another instance takes it only once it
 * has been out for a further interval, meaning the holder missed a run (it stopped or hung). The sports feed
 * scheduler keeps its backoff and cursors in the database, so a takeover carries on; only its request bucket is in
 * memory.
 *
 * <p>For jobs whose duplicates cost something: calls to the sports provider (its request budget is per account, not
 * per instance), or sweeps over whole tables. Jobs that only touch their own instance's memory (perf flush, socket
 * sweep), or that already share work row by row and run every second or so (lock and card-game
 * workers), don't need it: a lease would add a write per tick. Times come from PostgreSQL, so clock skew between
 * instances doesn't matter.
 *
 * <p>Schedule leased jobs with {@code fixedDelay} equal to the lease: the next tick then comes at least a full
 * interval after the lease was taken. A {@code fixedRate} tick could land a moment before the lease runs out and
 * skip every other run.
 */
@Component
public class JobLeases {
    private static final Logger log = LoggerFactory.getLogger(JobLeases.class);
    private static final String INSTANCE = ManagementFactory.getRuntimeMXBean().getName();

    private final JdbcTemplate jdbc;

    public JobLeases(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Takes or renews the job's lease for {@code every}; true if this instance may run the job now. */
    public boolean take(String job, Duration every) {
        return take(job, every, INSTANCE);
    }

    boolean take(String job, Duration every, String instance) {
        return take(job, every, every, instance);
    }

    /**
     * Takes the lease until {@code now() + hold}. Another instance may take it only once it has been out for
     * {@code grace}, which leaves its holder the first chance to renew.
     */
    boolean take(String job, Duration hold, Duration grace, String instance) {
        return jdbc.update("""
                INSERT INTO job_leases (job, leased_until, leased_by)
                VALUES (?, now() + make_interval(secs => ?), ?)
                ON CONFLICT (job) DO UPDATE SET leased_until = EXCLUDED.leased_until, leased_by = EXCLUDED.leased_by
                WHERE job_leases.leased_until <= now()
                  AND (job_leases.leased_by = EXCLUDED.leased_by
                       OR job_leases.leased_until <= now() - make_interval(secs => ?))
                """, job, seconds(hold), instance, seconds(grace)) == 1;
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    /**
     * Whether this instance holds the job's lease: it took it last, so it runs the job. A lease is renewed as it
     * runs out, so its holder keeps it between runs until it stops; work that follows the job between its runs (an
     * event the job would otherwise catch on its next run) checks this to run on one instance.
     */
    public boolean holds(String job) {
        return holds(job, INSTANCE);
    }

    boolean holds(String job, String instance) {
        return Boolean.TRUE.equals(jdbc.query("SELECT leased_by FROM job_leases WHERE job = ?",
                rs -> rs.next() && instance.equals(rs.getString("leased_by")), job));
    }

    /** Runs {@code task} if this instance takes the lease (see {@link #take}). */
    public void runOncePer(String job, Duration every, Runnable task) {
        boolean taken;
        try {
            taken = take(job, every);
        } catch (RuntimeException exception) {
            // The database is unreachable: the job's own queries would fail too. Try again next tick.
            log.warn("Could not take the lease for {}", job, exception);
            return;
        }
        if (taken) task.run();
    }

    /**
     * Like {@link #runOncePer(String, Duration, Runnable)}, for a job whose run can outlast its interval: the lease
     * covers the run for up to {@code longest}, then is cut back to {@code every} from the run's end, so the next run
     * still comes an interval later and a slow run can't overlap one on another instance. A run longer than
     * {@code longest} (a hang) can be taken over once a further interval has passed.
     */
    public void runOncePer(String job, Duration every, Duration longest, Runnable task) {
        runOncePer(job, every, longest, task, INSTANCE);
    }

    void runOncePer(String job, Duration every, Duration longest, Runnable task, String instance) {
        boolean taken;
        try {
            taken = take(job, longest, every, instance);
        } catch (RuntimeException exception) {
            log.warn("Could not take the lease for {}", job, exception);
            return;
        }
        if (!taken) return;
        try {
            task.run();
        } finally {
            try {
                jdbc.update("""
                        UPDATE job_leases SET leased_until = now() + make_interval(secs => ?)
                        WHERE job = ? AND leased_by = ?
                        """, seconds(every), job, instance);
            } catch (RuntimeException exception) {
                // The lease then runs out at now() + longest: a missed round or two, nothing worse.
                log.warn("Could not shorten the lease for {}", job, exception);
            }
        }
    }
}

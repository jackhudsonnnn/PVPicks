package com.p2picks.app.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** The per-minute route budgets: each new route kept is one row written at flush. */
class PerfRecorderTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PerfRecorder recorder =
            new PerfRecorder(jdbc, Clock.fixed(Instant.parse("2026-12-03T12:00:30Z"), ZoneOffset.UTC));

    @Test
    void onePlayersJunkPageRoutesCantCrowdOutOthersOrTheApi() {
        UUID junk = UUID.randomUUID();
        for (int i = 0; i < 1_000; i++) recorder.recordPage(junk, "PAGE", "/junk-" + i, 5);
        // A route already kept this minute still counts its timings.
        recorder.recordPage(junk, "PAGE", "/junk-0", 5);
        UUID honest = UUID.randomUUID();
        recorder.recordPage(honest, "PAGE", "/tables/$tableId", 5);
        recorder.recordPage(honest, "LCP", "/tables/$tableId", 5);
        for (int i = 0; i < PerfRecorder.MAX_KEYS; i++) {
            recorder.record(PerfRecorder.Source.CLIENT, "GET", "/api-" + i, 200, 5);
        }
        recorder.flushAll();
        verify(jdbc, times(PerfRecorder.MAX_PAGE_KEYS_PER_PLAYER + 2 + PerfRecorder.MAX_KEYS))
                .execute(any(ConnectionCallback.class));
    }

    @Test
    void pageRoutesShareOneBudgetAcrossPlayers() {
        for (int player = 0; player < 20; player++) {
            UUID id = UUID.randomUUID();
            for (int i = 0; i < PerfRecorder.MAX_PAGE_KEYS_PER_PLAYER; i++) {
                recorder.recordPage(id, "PAGE", "/p" + player + "-" + i, 5);
            }
        }
        recorder.flushAll();
        verify(jdbc, times(PerfRecorder.MAX_PAGE_KEYS)).execute(any(ConnectionCallback.class));
    }
}

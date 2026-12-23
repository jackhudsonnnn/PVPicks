package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;

/** Runs the client's U2Pick workflow through real HTTP; opt in with PVPICKS_FRONTEND_INTEGRATION=true. */
class BettingFrontendIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private BetLockService locks;

    @Test
    @EnabledIfEnvironmentVariable(named = "PVPICKS_FRONTEND_INTEGRATION", matches = "true")
    void clientRunsTheU2PickLifecycle() throws Exception {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'betuihost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'betuiplayer', 1, 'PLAYER', 'ACTIVE')
                """, host, player);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Bet UI', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        String file = "src/features/bets/betting-integration.test.tsx";

        runFrontendTest(file, Map.of("PVPICKS_TEST_TABLE_ID", table.toString(), "PVPICKS_TEST_PHASE", "pick",
                "PVPICKS_TEST_SESSIONS", sessions(host, player)));
        UUID bet = jdbc.queryForObject("SELECT id FROM bets WHERE table_id = ?", UUID.class, table);
        assertThat(bet).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM picks WHERE bet_id = ?", Integer.class, bet)).isEqualTo(2);
        JsonNode hostView = json.readTree(mvc.perform(get("/bets/" + bet).cookie(loginAs("betuihost")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode playerView = json.readTree(mvc.perform(get("/bets/" + bet).cookie(loginAs("betuiplayer")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hostView.path("myPick").asText()).isEqualTo("Cats");
        assertThat(playerView.path("myPick").asText()).isEqualTo("Dogs");
        assertThat(hostView.has("picks")).isFalse();
        assertThat(playerView.has("picks")).isFalse();

        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", bet);
        assertThat(locks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
        runFrontendTest(file, Map.of("PVPICKS_TEST_TABLE_ID", table.toString(), "PVPICKS_TEST_PHASE", "result",
                "PVPICKS_TEST_SESSIONS", sessions(host, player)));
        assertThat(jdbc.queryForMap("SELECT status, winning_choice FROM bets WHERE id = ?", bet))
                .containsEntry("status", "SETTLED").containsEntry("winning_choice", "Cats");
        // The host settled the table: the player's standing is recorded against them.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM standings WHERE table_id = ? AND user_id = ? AND host_id = ? AND reason = 'settle'
                  AND net_cents < 0
                """, Integer.class, table, player, host)).isEqualTo(1);
    }

    /** Fresh sessions for both players: the pick run signs the host out, which ends that session. */
    private String sessions(UUID host, UUID player) {
        return "betuihost:" + com.p2picks.app.security.TestSessions.token(context, host)
                + ",betuiplayer:" + com.p2picks.app.security.TestSessions.token(context, player);
    }
}

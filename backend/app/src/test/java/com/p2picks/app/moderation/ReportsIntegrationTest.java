package com.p2picks.app.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.p2picks.app.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ReportsIntegrationTest extends IntegrationTestSupport {
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID carol = UUID.randomUUID();
    private final UUID outsider = UUID.randomUUID();
    private final UUID table = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID message = UUID.randomUUID();

    private void seed(String prefix) {
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE'),
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, alice, prefix + "a", bob, prefix + "b", carol, prefix + "c",
                outsider, prefix + "o");
        jdbc.update("""
                INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'T', 'T', 1000000), (?, 'O', 'T', 1000000)
                """, table, other);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES
                (?, ?, 'HOST'), (?, ?, 'MEMBER'), (?, ?, 'MEMBER'), (?, ?, 'HOST')
                """, table, alice, table, bob, table, carol, other, outsider);
        jdbc.update("INSERT INTO chat_messages (id, table_id, kind, author_id, text) VALUES (?, ?, 'text', ?, 'rude')",
                message, table, bob);
    }


    private MockHttpServletRequestBuilder postJson(String path, Cookie session, Csrf csrf, String key, String body) {
        return post(path).cookie(session, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void reportsValidateContextKeepTheMessageAndAreRateLimited() throws Exception {
        seed("rep");
        Cookie session = loginAs("repa");
        Csrf csrf = csrf();
        String valid = """
                {"targetId":"%s","reason":"harassment","note":" mean ","tableId":"%s","messageId":"%s"}
                """.formatted(bob, table, message);

        mvc.perform(postJson("/reports", session, csrf, "report-self", """
                {"targetId":"%s","reason":"spam","note":""}""".formatted(alice))).andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "report-other-empty", """
                {"targetId":"%s","reason":"other","note":"  "}""".formatted(bob))).andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "report-foreign-table", """
                {"targetId":"%s","reason":"spam","note":"","tableId":"%s"}""".formatted(bob, other)))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "report-wrong-author", """
                {"targetId":"%s","reason":"spam","note":"","tableId":"%s","messageId":"%s"}"""
                .formatted(carol, table, message))).andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "report-extra", """
                {"targetId":"%s","reason":"spam","note":"","extra":1}""".formatted(bob)))
                .andExpect(status().isBadRequest());

        mvc.perform(postJson("/reports", session, csrf, "report-one", valid)).andExpect(status().isCreated());
        mvc.perform(postJson("/reports", session, csrf, "report-one", valid)).andExpect(status().isCreated());
        mvc.perform(postJson("/reports", session, csrf, "report-one", valid.replace("mean", "other")))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reports WHERE reporter_id = ?", Integer.class, alice))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT note || '|' || message_snapshot FROM reports WHERE reporter_id = ?",
                String.class, alice)).isEqualTo("mean|rude");

        // Reporting bob again while the report is open updates it: new reason and note, the message kept when no
        // table is given.
        mvc.perform(postJson("/reports", session, csrf, "report-again", """
                {"targetId":"%s","reason":"spam","note":"still at it"}""".formatted(bob)))
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reports WHERE reporter_id = ?", Integer.class, alice))
                .as("still one open report per person").isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT reason || '|' || note || '|' || message_snapshot FROM reports WHERE reporter_id = ?
                """, String.class, alice)).isEqualTo("spam|still at it|rude");
        jdbc.update("UPDATE reports SET status = 'DISMISSED' WHERE reporter_id = ?", alice);
        mvc.perform(postJson("/reports", session, csrf, "report-after-dismiss", """
                {"targetId":"%s","reason":"spam","note":""}""".formatted(bob))).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reports WHERE reporter_id = ?", Integer.class, alice))
                .as("a handled report doesn't block a new one").isEqualTo(2);

        // 20 new reports a rolling day: fill the day with handled ones, then a new person is refused but an update
        // to the open report isn't.
        for (int i = 2; i < ReportService.DAILY_LIMIT; i++) {
            jdbc.update("""
                    INSERT INTO reports (id, reporter_id, target_id, reason, note, status)
                    VALUES (?, ?, ?, 'spam', '', 'RESOLVED')
                    """, UUID.randomUUID(), alice, carol);
        }
        mvc.perform(postJson("/reports", session, csrf, "report-over", """
                {"targetId":"%s","reason":"spam","note":""}""".formatted(carol)))
                .andExpect(status().isTooManyRequests());
        mvc.perform(postJson("/reports", session, csrf, "report-update-at-limit", """
                {"targetId":"%s","reason":"offensive","note":""}""".formatted(bob))).andExpect(status().isCreated());
    }

    @Test
    void aBetGoesWithAReportWithItsQuestionAndChoices() throws Exception {
        seed("rbc");
        UUID bet = UUID.randomUUID();
        UUID elsewhere = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents, locks_at)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'Who chokes tonight?', '["Carol","Alice"]'::jsonb, 0, now()),
                       (?, ?, ?, 'u2pick', '{}'::jsonb, 'Elsewhere?', '["Yes","No"]'::jsonb, 0, now())
                """, bet, table, bob, elsewhere, other, outsider);
        Cookie session = loginAs("rbcc");
        Csrf csrf = csrf();
        String body = """
                {"targetId":"%s","reason":"offensive","note":"","tableId":"%s","betId":"%s"}""";
        // Only the person who proposed it, only where it was proposed, only at a table you're at, and not with a
        // message as well.
        mvc.perform(postJson("/reports", session, csrf, "bet-wrong-proposer", body.formatted(alice, table, bet)))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "bet-other-table", body.formatted(outsider, other, elsewhere)))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "bet-no-table", """
                {"targetId":"%s","reason":"offensive","note":"","betId":"%s"}""".formatted(bob, bet)))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "bet-and-message", """
                {"targetId":"%s","reason":"offensive","note":"","tableId":"%s","messageId":"%s","betId":"%s"}"""
                .formatted(bob, table, message, bet))).andExpect(status().isBadRequest());
        mvc.perform(postJson("/reports", session, csrf, "bet", body.formatted(bob, table, bet)))
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForMap("SELECT bet_id, message_id, message_snapshot FROM reports WHERE reporter_id = ?",
                carol)).containsEntry("bet_id", bet).containsEntry("message_id", null)
                .containsEntry("message_snapshot", "Bet: Who chokes tonight? (Carol / Alice)");
    }
}

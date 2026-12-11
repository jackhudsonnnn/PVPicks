package com.p2picks.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** {@code GET /config} sends the form rules, and the server refuses with the same sentence the app hints with. */
class FormRulesIntegrationTest extends IntegrationTestSupport {

    @Test
    void configSendsEveryFormRuleAndTheServerAnswersWithItsMessage() throws Exception {
        JsonNode forms = json.readTree(mvc.perform(get("/config")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("forms");
        assertThat(forms.path("chatMessage").path("max").intValue()).isEqualTo(2000);
        assertThat(forms.path("pollOptions").path("count").path("max").intValue()).isEqualTo(6);
        assertThat(forms.path("username").path("pattern").textValue()).isEqualTo("[a-z0-9_]+");
        assertThat(forms.fieldNames()).toIterable().containsExactlyInAnyOrder("chatMessage", "feedbackLink",
                "feedbackText", "password", "pollOptions", "pollQuestion", "reportNote", "reportNoteOther", "settleNote",
                "tableName",
                "u2pickOptions", "u2pickQuestion", "username");

        UUID user = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, password_hash, role, status) VALUES "
                + "(?, 'formrules', 1, ?, 'PLAYER', 'ACTIVE')", user, passwords.encode("a secure test password"));
        jdbc.update("INSERT INTO tables (id, name, emoji, quickpick_code) VALUES (?, 'Forms', 'T', 'FRM7QA')", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, user);
        Cookie session = loginAs("formrules");
        Csrf csrf = csrf();
        String tooLong = "x".repeat(2001);
        JsonNode refused = json.readTree(mvc.perform(chatSendPost(table, session, csrf, "too-long",
                        "{\"kind\":\"text\",\"text\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        assertThat(refused.path("message").textValue()).isEqualTo(forms.path("chatMessage").path("tooLong").textValue());

        JsonNode poll = json.readTree(mvc.perform(post("/tables/" + table + "/polls").cookie(session, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "same-options").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Which?\",\"options\":[\"Yes\",\"yes\"]}"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        assertThat(poll.path("message").textValue()).isEqualTo(forms.path("pollOptions").path("duplicate").textValue());
    }
}

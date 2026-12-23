package com.p2picks.app.suggestions;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a player was served and how long they looked at it is about them, so a deleted account's suggestions go; a bet
 * sent from one keeps its other terms and loses only the link.
 */
@Component
public class SuggestionAccountCleanup {
    private final JdbcTemplate jdbc;

    SuggestionAccountCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(UUID userId) {
        jdbc.update("DELETE FROM suggestions WHERE viewer_id = ?", userId);
        jdbc.update("DELETE FROM suggestion_teaching WHERE user_id = ?", userId);
    }
}

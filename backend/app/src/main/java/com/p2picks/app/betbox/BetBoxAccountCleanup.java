package com.p2picks.app.betbox;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Typed bets are the player's own words, so a deleted account's bet entry log rows are removed. */
@Component
public class BetBoxAccountCleanup {
    private final JdbcTemplate jdbc;

    BetBoxAccountCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(UUID userId) {
        jdbc.update("DELETE FROM bet_box_entries WHERE user_id = ?", userId);
    }
}

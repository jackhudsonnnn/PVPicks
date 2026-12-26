package com.p2picks.app.social;

import com.p2picks.app.security.SignupLinks;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Share links as sign-up sees them: which one a new person opened, and its 7 days starting again once they're in. */
@Component
class SignupShareLinks implements SignupLinks {
    private final JdbcTemplate jdbc;

    SignupShareLinks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> opened(UUID token) {
        return jdbc.queryForList("SELECT l.id FROM share_links l WHERE l.token_digest = ? AND l.used_by IS NULL AND "
                + ShareLinks.LIVE + " FOR KEY SHARE", UUID.class, ShareLinks.digest(token)).stream().findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void restart(UUID linkId) {
        jdbc.update("UPDATE share_links SET created_at = now() WHERE id = ? AND used_by IS NULL", linkId);
    }
}

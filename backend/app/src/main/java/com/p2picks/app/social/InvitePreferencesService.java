package com.p2picks.app.social;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.security.MutationAuthentication;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class InvitePreferencesService {
    private final JdbcTemplate jdbc;
    private final IdempotencyGuard idempotency;
    private final MutationAuthentication authentication;
    private final SocialRelationshipQueries relationships;

    InvitePreferencesService(
            JdbcTemplate jdbc, IdempotencyGuard idempotency, MutationAuthentication authentication,
            SocialRelationshipQueries relationships) {
        this.jdbc = jdbc;
        this.idempotency = idempotency;
        this.authentication = authentication;
        this.relationships = relationships;
    }


    record Preferences(String friends, String following, String followers) {}

    @Transactional
    public WriteOutcome replace(Jwt jwt, String key, Preferences preferences) {
        UUID userId = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "invite-preferences.replace.v1",
                preferences.friends() + "|" + preferences.following() + "|" + preferences.followers());
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            return WriteOutcome.REPLAYED;
        }
        jdbc.update("""
                INSERT INTO invite_preferences (user_id, friends, following, followers)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET friends = EXCLUDED.friends,
                    following = EXCLUDED.following, followers = EXCLUDED.followers, updated_at = clock_timestamp()
                """, userId, preferences.friends(), preferences.following(), preferences.followers());
        relationships.cancelIneligibleForRecipient(userId);
        return WriteOutcome.DONE;
    }
}

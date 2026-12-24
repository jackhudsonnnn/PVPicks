package com.p2picks.app.social;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.security.MutationAuthentication;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SocialMutationService {
    public enum Operation {
        FOLLOW("social.follow.v1"),
        UNFOLLOW("social.unfollow.v1"),
        BLOCK("social.block.v1"),
        UNBLOCK("social.unblock.v1");

        private final String fingerprintName;

        Operation(String fingerprintName) {
            this.fingerprintName = fingerprintName;
        }
    }


    private final JdbcTemplate jdbc;
    private final IdempotencyGuard idempotency;
    private final MutationAuthentication authentication;
    private final SocialRelationshipQueries relationships;

    SocialMutationService(JdbcTemplate jdbc, IdempotencyGuard idempotency, MutationAuthentication authentication,
            SocialRelationshipQueries relationships) {
        this.jdbc = jdbc;
        this.idempotency = idempotency;
        this.authentication = authentication;
        this.relationships = relationships;
    }

    @Transactional
    public WriteOutcome mutate(Jwt jwt, UUID targetId, String key, Operation operation) {
        UUID userId = UUID.fromString(jwt.getSubject());
        MutationAuthentication.PairStatus pair = authentication.lockActivePair(jwt, targetId);
        if (userId.equals(targetId)) {
            throw new Refusal(400, "bad_request", "You can't do that with yourself.");
        }
        if (pair == MutationAuthentication.PairStatus.TARGET_UNAVAILABLE) {
            throw Refusal.notFound("That person isn't here anymore.");
        }
        if (operation == Operation.FOLLOW && relationships.blocked(userId, targetId)) throw Refusal.notFound("That person isn't here anymore.");
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, operation.fingerprintName, targetId.toString());
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            return WriteOutcome.REPLAYED;
        }
        switch (operation) {
            case FOLLOW -> jdbc.update("""
                    INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)
                    ON CONFLICT (follower_id, followee_id) DO NOTHING
                    """, userId, targetId);
            case UNFOLLOW -> jdbc.update(
                    "DELETE FROM follows WHERE follower_id = ? AND followee_id = ?", userId, targetId);
            case BLOCK -> {
                jdbc.update("""
                        INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)
                        ON CONFLICT (blocker_id, blocked_id) DO NOTHING
                        """, userId, targetId);
                jdbc.update("""
                        DELETE FROM follows WHERE (follower_id = ? AND followee_id = ?)
                            OR (follower_id = ? AND followee_id = ?)
                        """, userId, targetId, targetId, userId);
                // A decline the blocker had from the other stays: a host can't block, unblock and follow to ask a
                // decliner again before its 30 days (security review, 2026-12-23). It's never shown or accepted.
                jdbc.update("""
                        UPDATE table_invites SET status = 'CANCELLED'
                        WHERE ((from_id = ? AND user_id = ? AND status = 'PENDING')
                            OR (from_id = ? AND user_id = ? AND status IN ('PENDING', 'DECLINED')))
                        """, userId, targetId, targetId, userId);
            }
            case UNBLOCK -> jdbc.update(
                    "DELETE FROM blocks WHERE blocker_id = ? AND blocked_id = ?", userId, targetId);
        }
        if (operation == Operation.FOLLOW || operation == Operation.UNFOLLOW) {
            relationships.cancelIneligibleForPair(userId, targetId);
        }
        return WriteOutcome.DONE;
    }

}

package com.p2picks.app.settlement;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.security.MutationAuthentication;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettlementReviewService {
    record Review(boolean authenticated, boolean player, boolean accessible, UUID pendingReviewRevision) {}
    public static class StaleReview extends Refusal {
        StaleReview() {
            super(409, "stale_review", "Something changed. Check the refreshed ledger before trying again.");
        }
    }
    public static class ReviewRequired extends Refusal {
        ReviewRequired() {
            super(409, "settlement_review_required", "Review the balance change before settling.");
        }
    }

    private static final String OPERATION = "settlement.review.acknowledge.v1";
    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;

    SettlementReviewService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
    }

    Review read(Jwt jwt, UUID other) {
        UUID actor = UUID.fromString(jwt.getSubject());
        List<Review> rows = jdbc.query("""
                SELECT viewer.role, EXISTS (
                    SELECT 1 FROM settlement_lines l
                    WHERE (l.payer_id = viewer.id AND l.payee_id = ?)
                       OR (l.payee_id = viewer.id AND l.payer_id = ?)
                ) AS accessible, review.revision
                FROM users viewer JOIN auth_sessions session ON session.user_id = viewer.id
                LEFT JOIN settlement_pair_reviews review
                  ON review.user_id = viewer.id AND review.other_user_id = ? AND review.reviewed_at IS NULL
                WHERE viewer.id = ? AND session.id = ? AND viewer.status = 'ACTIVE'
                  AND session.revoked_at IS NULL AND session.expires_at > clock_timestamp()
                """, (rs, row) -> new Review(true, "PLAYER".equals(rs.getString("role")),
                rs.getBoolean("accessible"), rs.getObject("revision", UUID.class)),
                other, other, other, actor, UUID.fromString(jwt.getId()));
        return rows.isEmpty() ? new Review(false, false, false, null) : rows.getFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireReviewed(UUID actor, UUID other) {
        Boolean pending = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM settlement_pair_reviews
                    WHERE user_id = ? AND other_user_id = ? AND reviewed_at IS NULL)
                """, Boolean.class, actor, other);
        if (Boolean.TRUE.equals(pending)) throw new ReviewRequired();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordReset(UUID actor, UUID other) {
        UUID revision = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO settlement_pair_reviews (user_id, other_user_id, revision)
                VALUES (?, ?, ?), (?, ?, ?)
                ON CONFLICT (user_id, other_user_id) DO UPDATE
                SET revision = EXCLUDED.revision, reviewed_at = NULL, updated_at = clock_timestamp()
                """, actor, other, revision, other, actor, revision);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void refreshPending(UUID actor, UUID other) {
        jdbc.update("""
                UPDATE settlement_pair_reviews SET revision = ?, updated_at = clock_timestamp()
                WHERE reviewed_at IS NULL
                  AND ((user_id = ? AND other_user_id = ?) OR (user_id = ? AND other_user_id = ?))
                """, UUID.randomUUID(), actor, other, other, actor);
    }

    @Transactional
    public WriteOutcome acknowledge(Jwt jwt, UUID other, UUID revision, String key) {
        if (!IdempotencyGuard.validKey(key) || other == null || revision == null) {
            throw new IllegalArgumentException("Invalid settlement review");
        }
        UUID actor = UUID.fromString(jwt.getSubject());
        Map<UUID, String> users = authentication.lockActiveWithTargets(jwt, List.of(other));
        if (users == null) return WriteOutcome.UNAUTHORIZED;
        if (!"PLAYER".equals(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, actor))) {
            return WriteOutcome.FORBIDDEN;
        }
        if (actor.equals(other)) throw new Refusal(400, "bad_request", "A settlement review needs two different people.");
        List<UUID> current = jdbc.query("""
                SELECT revision FROM settlement_pair_reviews
                WHERE user_id = ? AND other_user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getObject("revision", UUID.class), actor, other);
        if (current.isEmpty()) return WriteOutcome.NOT_FOUND;
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, OPERATION, other + "|" + revision);
        if (claim == IdempotencyGuard.Claim.CONFLICT) return WriteOutcome.CONFLICT;
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (!current.getFirst().equals(revision)) throw new StaleReview();
        jdbc.update("""
                UPDATE settlement_pair_reviews SET reviewed_at = COALESCE(reviewed_at, clock_timestamp())
                WHERE user_id = ? AND other_user_id = ?
                """, actor, other);
        return WriteOutcome.DONE;
    }
}

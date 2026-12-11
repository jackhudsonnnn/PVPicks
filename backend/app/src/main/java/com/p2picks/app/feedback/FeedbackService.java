package com.p2picks.app.feedback;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.security.MutationAuthentication;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
/** Players' feedback. Public so the demo can file some through the same path players use. */
public class FeedbackService {
    private final JdbcTemplate jdbc;
    private final IdempotencyGuard idempotency;
    private final MutationAuthentication authentication;

    FeedbackService(JdbcTemplate jdbc, IdempotencyGuard idempotency, MutationAuthentication authentication) {
        this.jdbc = jdbc;
        this.idempotency = idempotency;
        this.authentication = authentication;
    }


    public record Submission(String kind, String text, String link) {
        String canonical() {
            return kind + "|" + text.length() + ":" + text + "|"
                    + (link == null ? "-1:" : link.length() + ":" + link);
        }
    }

    @Transactional
    public WriteOutcome submit(Jwt jwt, String key, Submission submission) {
        UUID userId = UUID.fromString(jwt.getSubject());
        if (!authentication.lockActive(jwt)) {
            return WriteOutcome.UNAUTHORIZED;
        }
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "feedback.submit.v1",
                submission.canonical(), IdempotencyGuard.SuccessStatus.CREATED);
        if (claim == IdempotencyGuard.Claim.CONFLICT) {
            return WriteOutcome.CONFLICT;
        }
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            return WriteOutcome.REPLAYED;
        }
        jdbc.update("INSERT INTO feedback (id, user_id, kind, text, link) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), userId, submission.kind(), submission.text(), submission.link());
        return WriteOutcome.DONE;
    }
}

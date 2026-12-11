package com.p2picks.app.settlement;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.security.MutationAuthentication;
import java.math.BigInteger;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DebtCapService {
    static class OutstandingDebt extends Refusal {
        OutstandingDebt() {
            super(409, "points_down", "Settle everything you're down before changing your points limit.");
        }
    }

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final DebtQuery debt;

    DebtCapService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            DebtQuery debt) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.debt = debt;
    }

    @Transactional
    public WriteOutcome replace(Jwt jwt, String key, Integer capCents) {
        UUID userId = UUID.fromString(jwt.getSubject());
        if (!authentication.lockActive(jwt)) {
            return WriteOutcome.UNAUTHORIZED;
        }
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "debt-cap.replace.v1",
                capCents == null ? "off" : capCents.toString());
        if (claim == IdempotencyGuard.Claim.CONFLICT) return WriteOutcome.CONFLICT;
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        BigInteger currentDebt = debt.read(jwt).orElseThrow(MutationAuthentication.ExpiredSession::new);
        if (currentDebt.signum() != 0) throw new OutstandingDebt();
        jdbc.update("""
                INSERT INTO debt_caps (user_id, cap_cents) VALUES (?, ?)
                ON CONFLICT (user_id) DO UPDATE SET cap_cents = EXCLUDED.cap_cents,
                    updated_at = clock_timestamp()
                """, userId, capCents);
        return WriteOutcome.DONE;
    }
}

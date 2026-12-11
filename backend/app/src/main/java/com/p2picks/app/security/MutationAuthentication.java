package com.p2picks.app.security;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The start of every authenticated write: locks the caller's account row and shares a lock on their session row for
 * the rest of the transaction, so the session can't be revoked (or the account frozen) while the write runs. Every
 * revocation is an UPDATE or DELETE on {@code auth_sessions}, which waits for this lock.
 *
 * <p>That leaves only time: the session or the token reaching its expiry mid-transaction (a write that waited on
 * locks, say). The token is checked as soon as the session is locked, and both again right before commit; either one
 * lapsed throws {@link ExpiredSession}, which rolls the whole write back and answers 401 (the handler is
 * {@code SessionErrors}). The commit check uses the database clock as read at the lock, plus the time since on a
 * monotonic clock, so it costs no query.
 */
@Component
public class MutationAuthentication {
    private final JdbcTemplate jdbc;

    MutationAuthentication(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The caller isn't signed in for this write: the account isn't active, or the session is revoked or expired (now
     * or before commit). It rolls the write back and answers 401 (the handler is {@code SessionErrors}).
     */
    public static class ExpiredSession extends RuntimeException {}

    public enum PairStatus { AVAILABLE, TARGET_UNAVAILABLE }

    /** Locks the caller for the write, or throws {@link ExpiredSession}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockActive(Jwt jwt) {
        UUID userId = UUID.fromString(jwt.getSubject());
        if (jdbc.query("""
                SELECT id FROM users WHERE id = ? AND status = 'ACTIVE' FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), userId).isEmpty()) {
            throw new ExpiredSession();
        }
        lockSession(jwt);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PairStatus lockActivePair(Jwt jwt, UUID targetId) {
        UUID userId = UUID.fromString(jwt.getSubject());
        List<PairUser> users = jdbc.query("""
                SELECT id, status, role = 'PLAYER' AS player FROM users WHERE id IN (?, ?) ORDER BY id FOR UPDATE
                """, (rs, row) -> new PairUser(rs.getObject("id", UUID.class), rs.getString("status"),
                        rs.getBoolean("player")), userId, targetId);
        boolean active = users.stream().anyMatch(user -> user.id().equals(userId) && user.status().equals("ACTIVE"));
        if (!active) throw new ExpiredSession();
        lockSession(jwt);
        // Every pair action is between players (follows, blocks, invitations, table roles): an admin is no target.
        return users.stream().anyMatch(user -> user.id().equals(targetId) && user.player()
                && !user.status().equals("DELETED")) ? PairStatus.AVAILABLE : PairStatus.TARGET_UNAVAILABLE;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, String> lockActiveWithTargets(Jwt jwt, List<UUID> targetIds) {
        UUID userId = UUID.fromString(jwt.getSubject());
        List<UUID> ids = new ArrayList<>(targetIds);
        ids.add(userId);
        String postgresArray = "{" + String.join(",", ids.stream().map(UUID::toString).toList()) + "}";
        List<UserStatus> users = jdbc.query("""
                SELECT id, status FROM users WHERE id = ANY (?::uuid[]) ORDER BY id FOR UPDATE
                """, (rs, row) -> new UserStatus(rs.getObject("id", UUID.class), rs.getString("status")),
                postgresArray);
        boolean active = users.stream().anyMatch(user -> user.id().equals(userId) && user.status().equals("ACTIVE"));
        if (!active) throw new ExpiredSession();
        lockSession(jwt);
        Map<UUID, String> statuses = new LinkedHashMap<>();
        users.forEach(user -> statuses.put(user.id(), user.status()));
        return statuses;
    }

    /**
     * Shares a lock on the caller's live session and checks the token, then arranges the commit check. Throws
     * {@link ExpiredSession} when the session is revoked, expired or someone else's.
     */
    private void lockSession(Jwt jwt) {
        long queried = System.nanoTime();
        List<Long> left = jdbc.query("""
                SELECT (extract(epoch FROM expires_at - clock_timestamp()) * 1000)::bigint AS left_ms
                FROM auth_sessions
                WHERE id = ? AND user_id = ? AND revoked_at IS NULL AND expires_at > clock_timestamp() FOR SHARE
                """, (rs, row) -> rs.getLong("left_ms"), UUID.fromString(jwt.getId()),
                UUID.fromString(jwt.getSubject()));
        if (left.isEmpty()) throw new ExpiredSession();
        requireUnexpiredToken(jwt);
        // One check per transaction and session; kept in the transaction's own list, which a suspended transaction
        // takes with it.
        boolean registered = TransactionSynchronizationManager.getSynchronizations().stream()
                .anyMatch(sync -> sync instanceof CommitCheck check && check.jwt.getId().equals(jwt.getId()));
        if (!registered) {
            TransactionSynchronizationManager.registerSynchronization(
                    new CommitCheck(jwt, queried + left.getFirst() * 1_000_000));
        }
    }

    /** Right before commit: the session's expiry (database time at the lock, then a monotonic clock) and the token's. */
    private record CommitCheck(Jwt jwt, long sessionDeadline) implements TransactionSynchronization {
        @Override
        public void beforeCommit(boolean readOnly) {
            if (System.nanoTime() - sessionDeadline >= 0) throw new ExpiredSession();
            requireUnexpiredToken(jwt);
        }
    }

    private static void requireUnexpiredToken(Jwt jwt) {
        if (jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(Instant.now())) throw new ExpiredSession();
    }

    private record UserStatus(UUID id, String status) {}

    private record PairUser(UUID id, String status, boolean player) {}
}

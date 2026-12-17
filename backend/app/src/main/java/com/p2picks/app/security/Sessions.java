package com.p2picks.app.security;

import com.p2picks.app.common.Usernames;
import com.p2picks.app.common.AppMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Sessions {
    /** The password was right but the account is frozen; reported only after a correct password. */
    static class Frozen extends RuntimeException {}

    /**
     * How long a session lasts. Sign-in codes, admin passwords and the dev picker: 8 hours. A player signed in with
     * Google: 30 days, renewed for another 30 each day it's used, up to {@link #MAX_AGE} from sign-in. An admin signed
     * in with Google: 12 hours, never renewed (owner decision, 2026-12-17; ADR 0008).
     */
    enum Lifetime {
        SHORT(Duration.ofHours(8), false), PLAYER(Duration.ofDays(30), true), ADMIN(Duration.ofHours(12), false);

        final Duration duration;
        final boolean renewable;

        Lifetime(Duration duration, boolean renewable) {
            this.duration = duration;
            this.renewable = renewable;
        }
    }

    /** A renewable session is renewed at most once a day, on its first request after that. */
    static final Duration RENEW_AFTER = Duration.ofDays(1);

    /** A renewing session ends this long after its sign-in however much it's used: then it's Google again. */
    static final Duration MAX_AGE = Duration.ofDays(90);

    /** A new session's cookie value and how long the browser should keep it. */
    record Issued(String token, Duration maxAge) {}

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final String dummyHash;
    private final String issuer;

    Sessions(JdbcTemplate jdbc, PasswordEncoder passwords, JwtEncoder encoder, JwtDecoder decoder, AppMode mode) {
        this.issuer = SessionSecurity.issuer(mode);
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.encoder = encoder;
        this.decoder = decoder;
        this.dummyHash = passwords.encode("nonexistent-account");
    }

    /** Password sign-in, for admins only: players have no password and sign in with a code. */
    @Transactional
    public String login(String username, String password, String previousToken) {
        String normalized = Usernames.normalize(username);
        if (!Usernames.valid(normalized)
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            return null;
        }
        List<Account> accounts = jdbc.query("""
                SELECT id, password_hash, status FROM users
                WHERE username = ?::citext AND role = 'ADMIN' AND status IN ('ACTIVE', 'FROZEN') FOR UPDATE
                """, (rs, row) -> new Account(rs.getObject("id", UUID.class), rs.getString("password_hash"),
                        rs.getString("status")), normalized);
        Account account = accounts.isEmpty() ? null : accounts.getFirst();
        // An account without a usable hash (or no account) is checked against the dummy, so timing doesn't tell.
        boolean usable = account != null && account.passwordHash().startsWith("$2");
        boolean matches = passwords.matches(password, usable ? account.passwordHash() : dummyHash);
        if (!matches || !usable) {
            return null;
        }
        if (account.status().equals("FROZEN")) throw new Frozen();
        return issue(account.id(), previousToken, Lifetime.SHORT).token();
    }

    /**
     * Signs in as an active account without a password: a player's sign-in code ({@link SignInCodes}) or the dev
     * demo picker ({@link PasswordlessSignIn}). Null when there's no such account; {@link Frozen} when it's frozen.
     */
    @Transactional
    String signInWithoutPassword(UUID userId, String previousToken) {
        List<String> status = jdbc.queryForList("""
                SELECT status FROM users WHERE id = ? AND status IN ('ACTIVE', 'FROZEN') FOR UPDATE
                """, String.class, userId);
        if (status.isEmpty()) return null;
        if (status.getFirst().equals("FROZEN")) throw new Frozen();
        return issue(userId, previousToken, Lifetime.SHORT).token();
    }

    /**
     * Signs in with Google as an account the caller has locked and found active: players for 30 days, renewed while
     * used; admins for 12 hours.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    Issued signInWithGoogle(UUID accountId, boolean admin, String previousToken) {
        return issue(accountId, previousToken, admin ? Lifetime.ADMIN : Lifetime.PLAYER);
    }

    /**
     * Renews a renewable session issued more than {@link #RENEW_AFTER} ago: a full lifetime from now, under the same
     * session id, but never past {@link #MAX_AGE} from its first sign-in. The database decides, so a session renews at
     * most once a day whichever of its tokens is presented. Empty when it isn't due, isn't renewable, or ended.
     */
    Optional<Issued> renewIfDue(Jwt jwt) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        if (jwt.getIssuedAt() == null || jwt.getIssuedAt().plus(RENEW_AFTER).isAfter(now)) return Optional.empty();
        UUID account = UUID.fromString(jwt.getSubject());
        UUID session = UUID.fromString(jwt.getId());
        List<java.sql.Timestamp> renewed = jdbc.queryForList("""
                UPDATE auth_sessions SET expires_at = least(?, created_at + ?::interval)
                WHERE id = ? AND user_id = ? AND renewable AND revoked_at IS NULL AND expires_at > now()
                  AND least(?, created_at + ?::interval) > expires_at + interval '1 day'
                RETURNING expires_at
                """, java.sql.Timestamp.class, java.sql.Timestamp.from(now.plus(Lifetime.PLAYER.duration)),
                MAX_AGE.toDays() + " days", session, account,
                java.sql.Timestamp.from(now.plus(Lifetime.PLAYER.duration)), MAX_AGE.toDays() + " days");
        if (renewed.isEmpty()) return Optional.empty();
        Instant expiresAt = renewed.getFirst().toInstant().truncatedTo(ChronoUnit.SECONDS);
        return Optional.of(new Issued(token(account, session, now, expiresAt), Duration.between(now, expiresAt)));
    }

    /** Whether the password matches the account's (false for an account that has none yet). */
    boolean matches(UUID accountId, String password) {
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > 72) return false;
        List<String> hashes = jdbc.queryForList("SELECT password_hash FROM users WHERE id = ?", String.class,
                accountId);
        String hash = hashes.isEmpty() ? null : hashes.getFirst();
        return passwords.matches(password, hash == null || !hash.startsWith("$2") ? dummyHash : hash)
                && hash != null && hash.startsWith("$2");
    }

    /** Sets a new password and ends the account's other sessions, keeping {@code currentSession}. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    void changePassword(UUID accountId, UUID currentSession, String password) {
        jdbc.update("UPDATE users SET password_hash = ? WHERE id = ?", passwords.encode(password), accountId);
        jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE user_id = ? AND id <> ? AND revoked_at IS NULL",
                accountId, currentSession);
    }

    private Issued issue(UUID accountId, String previousToken, Lifetime lifetime) {
        if (previousToken != null) {
            try {
                Jwt previous = decoder.decode(previousToken);
                revoke(UUID.fromString(previous.getId()));
            } catch (JwtException exception) {
                // An invalid or expired old cookie cannot authenticate or be revoked.
            }
        }

        UUID sessionId = UUID.randomUUID();
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(lifetime.duration);
        jdbc.update("""
                INSERT INTO auth_sessions (id, user_id, created_at, expires_at, renewable) VALUES (?, ?, ?, ?, ?)
                """, sessionId, accountId, java.sql.Timestamp.from(issuedAt), java.sql.Timestamp.from(expiresAt),
                lifetime.renewable);
        return new Issued(token(accountId, sessionId, issuedAt, expiresAt), lifetime.duration);
    }

    private String token(UUID accountId, UUID sessionId, Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer)
                .subject(accountId.toString()).id(sessionId.toString())
                .issuedAt(issuedAt).expiresAt(expiresAt).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    public void revoke(UUID sessionId) {
        jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE id = ? AND revoked_at IS NULL", sessionId);
    }

    record Account(UUID id, String passwordHash, String status) {}
}

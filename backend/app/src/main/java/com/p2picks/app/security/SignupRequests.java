package com.p2picks.app.security;

import com.p2picks.app.common.AdminAuditLog;
import com.p2picks.app.common.Refusal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Joining needs the admin's approval (owner decision, 2026-12-23). A Google account with no P2Picks account picks a
 * username and accepts the Terms as before, but that files a request here instead of creating the account. An admin
 * approves it in the admin portal (Users, Sign-up requests), which creates the account with that username, or declines
 * it, which deletes it. The person finds out by signing in again. One request per Google account; a request is deleted
 * once decided or {@link #LIFETIME} old, so nothing is kept about someone who never joined. Admins
 * ({@code pvpicks.google.admins}) sign up directly, and accounts that exist sign in as usual. A request remembers the
 * share link the person opened, whose 7 days start again when they're let in ({@link SignupLinks}).
 */
@Service
class SignupRequests {
    static final String REQUESTED =
            "Request sent: once the admin lets you in, continue with Google again to sign in.";
    static final String WAITING =
            "Your request is still waiting for the admin, so continue with Google again once they let you in.";
    static final String FULL = "Too many people are waiting to join right now.";
    static final String GONE = "That request isn't here anymore.";
    static final String NAME_TAKEN =
            "Someone took that username after the request was sent, so decline it and let them ask again with a new one.";
    static final String HAS_ACCOUNT = "That person already has an account, so the request was removed.";
    /** How long a request waits before it's deleted. */
    static final Duration LIFETIME = Duration.ofDays(30);
    /** Open requests at once, so a flood of new Google accounts can't fill the table; far above a friends' beta. */
    static final int CAP = 200;
    static final int PAGE = 50;
    private static final Logger log = LoggerFactory.getLogger(SignupRequests.class);
    private static final String LIVE = "created_at > now() - make_interval(days => " + LIFETIME.toDays() + ")";

    record Request(UUID id, String username, String email, OffsetDateTime createdAt, OffsetDateTime expiresAt) {}

    record Page(List<Request> items, String nextCursor) {}

    record Approved(UUID accountId, String username) {}

    private final JdbcTemplate jdbc;
    private final AdminAuditLog audit;
    private final SignupLinks links;

    SignupRequests(JdbcTemplate jdbc, AdminAuditLog audit, SignupLinks links) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.links = links;
    }

    /** Whether this Google account has a request waiting; its email follows Google's if it changed meanwhile. */
    @Transactional
    boolean waiting(String googleSub, String verifiedEmail) {
        int found = jdbc.update("UPDATE signup_requests SET email = COALESCE(?::citext, email) WHERE google_sub = ? AND "
                + LIVE, verifiedEmail, googleSub);
        return found > 0;
    }

    /**
     * Files the request with a username already checked for shape. Refused when the username is taken (by an account or
     * another request), when this Google account has one waiting, or when {@link #CAP} are waiting. {@code linkToken}
     * is the share link they opened, or null; one that doesn't work anymore is left out, never a reason to refuse.
     */
    @Transactional
    void file(String googleSub, String email, String username, UUID linkToken) {
        jdbc.update("DELETE FROM signup_requests WHERE NOT (" + LIVE + ") AND (google_sub = ? OR username = ?::citext)",
                googleSub, username);
        if (waiting(googleSub, email)) throw new Refusal(409, "already_requested", WAITING);
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE username = ?::citext)",
                Boolean.class, username))) {
            throw new Refusal(409, "username_taken", GoogleAccounts.TAKEN);
        }
        Integer open = jdbc.queryForObject("SELECT count(*) FROM signup_requests WHERE " + LIVE, Integer.class);
        if (open != null && open >= CAP) {
            Long seconds = jdbc.queryForObject("""
                    SELECT ceil(extract(epoch FROM min(created_at) + make_interval(days => ?) - now()))::bigint
                    FROM signup_requests WHERE %s
                    """.formatted(LIVE), Long.class, (int) LIFETIME.toDays());
            throw Refusal.tooMany("too_many_requests", FULL, seconds == null ? 3600 : seconds);
        }
        UUID link = linkToken == null ? null : links.opened(linkToken).orElse(null);
        int inserted = jdbc.update("""
                INSERT INTO signup_requests (id, google_sub, email, username, link_id) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, UUID.randomUUID(), googleSub, email, username, link);
        if (inserted == 0) {
            if (waiting(googleSub, email)) throw new Refusal(409, "already_requested", WAITING);
            throw new Refusal(409, "username_taken", GoogleAccounts.TAKEN);
        }
    }

    /** Whether a username is held by a waiting request. */
    boolean holds(String username) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM signup_requests WHERE username = ?::citext AND " + LIVE + ")",
                Boolean.class, username));
    }

    /** Waiting requests, oldest first (first come, first served), 50 a page. Each page read is audited: it shows emails. */
    @Transactional
    Page list(Jwt admin, String cursor) {
        Timestamp after = null;
        UUID afterId = null;
        if (cursor != null) {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor)).split("\\|", 2);
            if (parts.length != 2) throw new IllegalArgumentException("cursor");
            after = Timestamp.from(OffsetDateTime.parse(parts[0]).toInstant());
            afterId = UUID.fromString(parts[1]);
        }
        List<Request> rows = jdbc.query("""
                SELECT id, username::text AS username, email::text AS email, created_at,
                       created_at + make_interval(days => ?) AS expires_at
                FROM signup_requests
                WHERE %s AND (?::timestamptz IS NULL OR (created_at, id) > (?::timestamptz, ?::uuid))
                ORDER BY created_at, id LIMIT ?
                """.formatted(LIVE), (rs, row) -> new Request(rs.getObject("id", UUID.class),
                        rs.getString("username"), rs.getString("email"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("expires_at", OffsetDateTime.class)),
                (int) LIFETIME.toDays(), after, after, afterId, PAGE + 1);
        String next = null;
        if (rows.size() > PAGE) {
            rows = rows.subList(0, PAGE);
            Request last = rows.getLast();
            next = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString((last.createdAt() + "|" + last.id()).getBytes());
        }
        audit.record(admin, AdminAuditLog.Action.VIEW_SIGNUP_REQUESTS, null);
        return new Page(rows, next);
    }

    /** Deletes this Google account's request, if any: once it has an account, or as that account is deleted. */
    void forget(String googleSub) {
        if (googleSub != null) jdbc.update("DELETE FROM signup_requests WHERE google_sub = ?", googleSub);
    }

    /**
     * Creates the account the request asked for (its username, Google id and email; the Terms accepted when it was
     * filed), starts the days of the link they came from again, and deletes the request. They sign in with Google as usual from then on.
     */
    @Transactional
    Approved approve(Jwt admin, UUID requestId) {
        // The link before the request, the order its deletion (with its maker's account) locks them in. A refusal
        // below undoes it.
        jdbc.queryForList("SELECT link_id FROM signup_requests WHERE id = ? AND link_id IS NOT NULL", UUID.class,
                requestId).forEach(links::restart);
        List<Pending> found = jdbc.query("""
                SELECT google_sub, email::text AS email, username::text AS username, created_at
                FROM signup_requests WHERE id = ? AND %s FOR UPDATE
                """.formatted(LIVE), (rs, row) -> new Pending(rs.getString("google_sub"), rs.getString("email"),
                        rs.getString("username"), rs.getObject("created_at", OffsetDateTime.class)), requestId);
        if (found.isEmpty()) throw Refusal.notFound(GONE);
        Pending request = found.getFirst();
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM users WHERE google_sub = ? AND status IN ('ACTIVE', 'FROZEN'))
                """, Boolean.class, request.googleSub()))) {
            jdbc.update("DELETE FROM signup_requests WHERE id = ?", requestId);
            throw new Refusal(409, "already_signed_up", HAS_ACCOUNT);
        }
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO users (id, username, hue, role, status, google_sub, email, terms_accepted_at)
                VALUES (?, ?, ?, 'PLAYER', 'ACTIVE', ?, ?, ?) ON CONFLICT DO NOTHING
                """, id, request.username(), ThreadLocalRandom.current().nextInt(1, 6), request.googleSub(),
                request.email(), request.createdAt());
        if (inserted == 0) throw new Refusal(409, "username_taken", NAME_TAKEN);
        jdbc.update("DELETE FROM signup_requests WHERE id = ?", requestId);
        audit.record(admin, AdminAuditLog.Action.APPROVE_SIGNUP, id);
        return new Approved(id, request.username());
    }

    /** Deletes the request, email and all, and audits it without a trace of who; gone already is fine. */
    @Transactional
    void decline(Jwt admin, UUID requestId) {
        List<UUID> declined = jdbc.queryForList(
                "DELETE FROM signup_requests WHERE id = ? RETURNING id", UUID.class, requestId);
        if (!declined.isEmpty()) audit.record(admin, AdminAuditLog.Action.DECLINE_SIGNUP, null);
    }

    /** Deletes requests older than {@link #LIFETIME}, daily; reads already skip them. */
    @Scheduled(cron = "${pvpicks.signup-requests.cleanup-cron:0 55 4 * * *}")
    void deleteExpired() {
        try {
            int deleted = jdbc.update("DELETE FROM signup_requests WHERE NOT (" + LIVE + ")");
            if (deleted > 0) log.info("Deleted {} sign-up requests older than {}", deleted, LIFETIME);
        } catch (RuntimeException exception) {
            log.warn("Sign-up request cleanup failed; it will run again at the next scheduled time", exception);
        }
    }

    private record Pending(String googleSub, String email, String username, OffsetDateTime createdAt) {}
}

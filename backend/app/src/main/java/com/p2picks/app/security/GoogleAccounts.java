package com.p2picks.app.security;

import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.Usernames;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who a Google sign-in is (ADR 0008). An account is linked to its Google subject id, never to its email, which can
 * change. The first sign-in creates nothing: it leaves a pending sign-up ({@link GoogleCookies}) until the person picks
 * a username and confirms they're 18 or older and agree to the Terms and Privacy Policy. Admins are the Google accounts
 * whose verified email is in {@code pvpicks.google.admins}, checked at every sign-in, so removing one from the list
 * stops their next sign-in. Anyone else's sign-up files a request the admin approves ({@link SignupRequests}).
 */
@Service
class GoogleAccounts {
    static final String FROZEN = "This account is frozen. Talk to the admin.";
    static final String NOT_ADMIN = "This Google account isn't an admin here anymore.";
    static final String TERMS = "Confirm you're 18 or older and agree to the Terms and Privacy Policy.";
    static final String TAKEN = "Someone already has that username.";
    static final String ALREADY = "This Google account already has a P2Picks account. Continue with Google to sign in.";
    static final String ADMIN_TAKEN = "That email already belongs to another admin account. Ask the owner.";

    /** What a Google sign-in led to. */
    sealed interface Outcome {
        /** A returning account, signed in once {@code /welcome} finishes it ({@link #finishSignIn}). */
        record SignIn(GoogleCookies.Pending.SignIn pending) implements Outcome {}

        record SignUp(GoogleCookies.Pending.SignUp pending) implements Outcome {}

        record Failed(String message) implements Outcome {}
    }

    private final JdbcTemplate jdbc;
    private final Sessions sessions;
    private final GoogleSettings settings;
    private final SignupRequests requests;

    GoogleAccounts(JdbcTemplate jdbc, Sessions sessions, GoogleSettings settings, SignupRequests requests) {
        this.jdbc = jdbc;
        this.sessions = sessions;
        this.settings = settings;
        this.requests = requests;
    }

    /**
     * The account linked to this Google id, to sign in from {@code /welcome}, or a sign-up when there's none. The
     * session isn't issued here: the return from Google is a navigation from Google's site, so the browser holds back
     * its SameSite=Strict session cookie, and the earlier session couldn't be ended. {@link #finishSignIn} runs on the
     * app's own request, which carries it.
     */
    @Transactional
    Outcome signIn(String googleSub, String email, boolean emailVerified) {
        String verified = emailVerified ? email : null;
        List<Account> linked = jdbc.query("""
                SELECT id, role, status FROM users WHERE google_sub = ? AND status IN ('ACTIVE', 'FROZEN') FOR UPDATE
                """, (rs, row) -> new Account(rs.getObject("id", UUID.class), rs.getString("role"),
                        rs.getString("status")), googleSub);
        if (linked.isEmpty()) {
            // Joining needs the admin's approval (owner decision, 2026-12-23): a request already filed waits.
            boolean admin = settings.admin(verified);
            if (!admin && requests.waiting(googleSub, verified)) return new Outcome.Failed(SignupRequests.WAITING);
            return new Outcome.SignUp(new GoogleCookies.Pending.SignUp(googleSub, verified, admin));
        }
        Account account = linked.getFirst();
        if (account.status().equals("FROZEN")) return new Outcome.Failed(FROZEN);
        boolean admin = account.role().equals("ADMIN");
        if (admin && !settings.admin(verified)) return new Outcome.Failed(NOT_ADMIN);
        // Google's verified email follows the account if it changes there.
        if (verified != null) {
            jdbc.update("UPDATE users SET email = ? WHERE id = ? AND email IS DISTINCT FROM ?::citext", verified,
                    account.id(), verified);
        }
        return new Outcome.SignIn(new GoogleCookies.Pending.SignIn(account.id(), UUID.randomUUID().toString()));
    }

    /**
     * Signs in the account Google vouched for a moment ago, ending the browser's earlier session ({@code previousToken},
     * whoever's it was). Refused if the account was frozen or deleted since.
     */
    @Transactional
    Sessions.Issued finishSignIn(GoogleCookies.Pending.SignIn pending, String previousToken) {
        List<String> roles = jdbc.queryForList("""
                SELECT role FROM users WHERE id = ? AND status = 'ACTIVE' AND google_sub IS NOT NULL FOR UPDATE
                """, String.class, pending.accountId());
        if (roles.isEmpty()) throw new Refusal(410, "sign_in_expired", GoogleSignUpController.EXPIRED);
        return sessions.signInWithGoogle(pending.accountId(), roles.getFirst().equals("ADMIN"), previousToken);
    }

    /**
     * Creates an admin's account with its chosen username and signs it in; for anyone else, files a request with that
     * username for the admin to approve ({@link SignupRequests}) and returns empty. A repeat (the account already exists
     * for this Google id) is refused rather than signed in, so a copied pending cookie can't open the account: signing
     * in always goes through Google.
     */
    @Transactional
    java.util.Optional<Sessions.Issued> signUp(GoogleCookies.Pending.SignUp pending, String requested, boolean agreed,
            UUID linkToken, String previousToken) {
        if (!agreed) throw new Refusal(400, "terms_required", TERMS);
        if (linked(pending.googleSub())) throw new Refusal(409, "already_signed_up", ALREADY);
        String username = Usernames.normalize(requested);
        var problem = Usernames.problem(username);
        if (problem.isPresent()) throw new Refusal(400, "invalid_username", problem.get());
        if (AbusiveLanguage.contains(username)) throw new Refusal(400, "invalid_username", AbusiveLanguage.MESSAGE);
        // Whether it's an admin was decided when Google vouched for the email; checked again in case the list changed.
        boolean admin = pending.admin() && settings.admin(pending.email());
        if (!admin) {
            requests.file(pending.googleSub(), pending.email(), username, linkToken);
            return java.util.Optional.empty();
        }
        if (requests.holds(username)) throw new Refusal(409, "username_taken", TAKEN);
        // An admin is pinned to the Google account that first claimed the email: another Google account showing the
        // same address (a reused work address, say) doesn't become a second admin.
        if (admin && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM users WHERE role = 'ADMIN' AND email = ?::citext AND google_sub <> ?
                               AND status IN ('ACTIVE', 'FROZEN'))
                """, Boolean.class, pending.email(), pending.googleSub()))) {
            throw new Refusal(409, "admin_taken", ADMIN_TAKEN);
        }
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO users (id, username, hue, role, status, google_sub, email, terms_accepted_at)
                VALUES (?, ?, ?, 'ADMIN', 'ACTIVE', ?, ?, now()) ON CONFLICT DO NOTHING
                """, id, username, ThreadLocalRandom.current().nextInt(1, 6), pending.googleSub(), pending.email());
        if (inserted == 0) {
            // The Google id was linked meanwhile (another tab), or the username is taken.
            if (linked(pending.googleSub())) throw new Refusal(409, "already_signed_up", ALREADY);
            throw new Refusal(409, "username_taken", TAKEN);
        }
        // Filed before this email joined the admin list: the account replaces it.
        requests.forget(pending.googleSub());
        return java.util.Optional.of(sessions.signInWithGoogle(id, true, previousToken));
    }

    /**
     * A username to offer a new account: the start of its email, if that makes a valid one nobody has. Empty
     * otherwise; the person types their own.
     */
    String suggestion(String email) {
        if (email == null) return "";
        String local = email.substring(0, Math.max(0, email.indexOf('@'))).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_]", "");
        String name = local.length() > 15 ? local.substring(0, 15) : local;
        if (!Usernames.valid(name) || AbusiveLanguage.contains(name)) return "";
        Boolean taken = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE username = ?::citext)",
                Boolean.class, name);
        return Boolean.TRUE.equals(taken) || requests.holds(name) ? "" : name;
    }

    private boolean linked(String googleSub) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM users WHERE google_sub = ? AND status IN ('ACTIVE', 'FROZEN'))
                """, Boolean.class, googleSub));
    }

    /**
     * At startup, ends the sessions of Google admins whose email is no longer on the list, so removing one takes
     * effect at the restart that applies the change rather than when their session runs out.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    void endDelistedAdminSessions() {
        if (!settings.enabled()) return;
        List<UUID> admins = jdbc.query("""
                SELECT id, email::text AS email FROM users
                WHERE role = 'ADMIN' AND google_sub IS NOT NULL AND status IN ('ACTIVE', 'FROZEN')
                """, (rs, row) -> settings.admin(rs.getString("email")) ? null : rs.getObject("id", UUID.class))
                .stream().filter(java.util.Objects::nonNull).toList();
        for (UUID admin : admins) {
            jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL", admin);
        }
    }

    private record Account(UUID id, String role, String status) {}
}

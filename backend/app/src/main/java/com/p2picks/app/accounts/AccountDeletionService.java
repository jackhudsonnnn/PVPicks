package com.p2picks.app.accounts;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.AdminAuditLog;
import com.p2picks.app.betbox.BetBoxAccountCleanup;
import com.p2picks.app.suggestions.SuggestionAccountCleanup;
import com.p2picks.app.bets.AccountBetWashes;
import com.p2picks.app.bets.BetAccountChecks;
import com.p2picks.app.chat.ChatAccountCleanup;
import com.p2picks.app.feedback.FeedbackAccountCleanup;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.settlement.SettlementAccountChanges;
import com.p2picks.app.social.SocialAccountCleanup;
import com.p2picks.app.tables.TableAccountChanges;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import com.p2picks.app.common.PostgresText;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deleting your own account. You must be square first: no Active or Pending bets, no unsettled table points and
 * no open receipts. Then personal data goes (profile, relationships, preferences, chat text and GIFs, reactions,
 * feedback, debt cap, memberships and invitations) and the account becomes "Deleted user", which bets, the ledger
 * and receipts keep referring to. Moderation records (reports, strikes) are kept. Tables you hosted are recovered.
 */
@Service
class AccountDeletionService {
    /** Why deletion is blocked, in the words the refusal lists. */
    enum Blocker {
        OPEN_BETS("you're in an Active or Pending bet"),
        UNSETTLED_POINTS("the host hasn't settled points from a bet you won or lost"),
        OPEN_RECEIPTS("you have receipts that aren't settled");

        final String reason;

        Blocker(String reason) {
            this.reason = reason;
        }
    }

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final AccountStatus status;
    private final BetAccountChecks bets;
    private final SettlementAccountChanges settlement;
    private final TableAccountChanges tables;
    private final ChatAccountCleanup chat;
    private final SocialAccountCleanup social;
    private final FeedbackAccountCleanup feedback;
    private final AccountBetWashes washes;
    private final AdminAuditLog auditLog;
    private final BetBoxAccountCleanup betBox;
    private final SuggestionAccountCleanup suggestions;

    AccountDeletionService(JdbcTemplate jdbc, MutationAuthentication authentication,
            AccountStatus status, BetAccountChecks bets, SettlementAccountChanges settlement,
            TableAccountChanges tables, ChatAccountCleanup chat, SocialAccountCleanup social,
            FeedbackAccountCleanup feedback, AccountBetWashes washes, AdminAuditLog auditLog,
            BetBoxAccountCleanup betBox, SuggestionAccountCleanup suggestions) {
        this.suggestions = suggestions;
        this.auditLog = auditLog;
        this.betBox = betBox;
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.status = status;
        this.bets = bets;
        this.settlement = settlement;
        this.tables = tables;
        this.chat = chat;
        this.social = social;
        this.feedback = feedback;
        this.washes = washes;
    }

    /**
     * Deletes the caller's account once they've typed their own username (there's no password to confirm
     * with). Refused while they're in open bets or owe or are owed anything.
     */
    @Transactional
    public WriteOutcome delete(Jwt jwt, String typedUsername) {
        authentication.lockActive(jwt);
        UUID user = UUID.fromString(jwt.getSubject());
        String username = jdbc.queryForObject("SELECT username::text FROM users WHERE id = ? AND role = 'PLAYER'",
                String.class, user);
        if (username == null || typedUsername == null
                || !username.equalsIgnoreCase(PostgresText.trim(typedUsername))) {
            throw new Refusal(403, "wrong_username", "That isn't your username.");
        }
        List<Blocker> blockers = new ArrayList<>();
        if (bets.inOpenBets(user)) blockers.add(Blocker.OPEN_BETS);
        if (bets.hasUnsettledPoints(user)) blockers.add(Blocker.UNSETTLED_POINTS);
        if (settlement.hasOpenReceipts(user)) blockers.add(Blocker.OPEN_RECEIPTS);
        if (!blockers.isEmpty()) {
            throw new Refusal(409, "account_not_square", "Settle your points first: "
                    + String.join("; ", blockers.stream().map(blocker -> blocker.reason).toList()) + ".");
        }

        erase(user);
        return WriteOutcome.DONE;
    }

    /** What the admin's delete reports: how many open bets it washed. */
    record AdminResult(WriteOutcome outcome, int washedBets) {}

    /**
     * The admin deletes a player outright (domain rules, "Admin account deletion"), with no need to be square:
     * every open bet they proposed or picked in is washed for everyone, then their account is deleted as if they'd
     * done it themselves. Points already won or lost, settle-ups and receipts stay, under "Deleted user". Their
     * username becomes free. Returns {@code UNAUTHORIZED} for a bad admin session and {@code NOT_FOUND} when
     * there's no such player.
     */
    @Transactional
    public AdminResult deleteByAdmin(Jwt adminJwt, UUID player) {
        authentication.lockActive(adminJwt);
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM users WHERE id = ? AND role = 'PLAYER' AND status IN ('ACTIVE', 'FROZEN'))
                """, Boolean.class, player);
        if (!Boolean.TRUE.equals(exists)) throw Refusal.notFound("That player isn't here anymore.");
        int washed = washes.washOpenBetsOf(player);
        // Locked after the bets: their order puts users first, and this row is already locked if they had any.
        jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, player);
        erase(player);
        // In the same transaction, so the deletion and its audit entry commit together or not at all.
        auditLog.record(adminJwt, AdminAuditLog.Action.DELETE_PLAYER, player, washed + " open bets washed");
        return new AdminResult(WriteOutcome.DONE, washed);
    }

    /** Removes the account's personal data, ends its sessions and marks it deleted, freeing the username. */
    private void erase(UUID user) {
        tables.deleted(user);
        chat.deleted(user);
        social.deleted(user);
        feedback.deleted(user);
        betBox.deleted(user);
        suggestions.deleted(user);
        settlement.deleted(user);
        status.revokeSessions(user);
        jdbc.update("""
                UPDATE users SET status = 'DELETED', deleted_at = clock_timestamp(), username = NULL, hue = NULL,
                                 google_sub = NULL, email = NULL
                WHERE id = ?
                """, user);
    }
}

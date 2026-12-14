package com.p2picks.app.tables;

import com.p2picks.app.common.BetTypes;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.security.MutationAuthentication;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TableSettingsService {
    /**
     * {@code sportsModesOff} and {@code leaguesOff}: the sports modes and leagues turned off, in
     * {@link BetTypes} order, each replacing the table's list. Null leaves a setting as it is.
     */
    record Changes(Boolean hostsOnlyBets, Boolean u2pickEnabled, Boolean pollsEnabled, Boolean jackblackEnabled,
            Boolean holdemEnabled, List<String> sportsModesOff, List<String> leaguesOff) {
        Changes(Boolean hostsOnlyBets, Boolean u2pickEnabled, Boolean pollsEnabled) {
            this(hostsOnlyBets, u2pickEnabled, pollsEnabled, null, null, null, null);
        }

        Changes(Boolean hostsOnlyBets, Boolean u2pickEnabled, Boolean pollsEnabled, Boolean jackblackEnabled,
                Boolean holdemEnabled) {
            this(hostsOnlyBets, u2pickEnabled, pollsEnabled, jackblackEnabled, holdemEnabled, null, null);
        }
    }
    private record Settings(boolean hostsOnlyBets, boolean u2pickEnabled, boolean pollsEnabled,
            boolean jackblackEnabled, boolean holdemEnabled, List<String> sportsModesOff, List<String> leaguesOff) {}

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final ChatMessageWriter chatMessages;
    private final Outbox outbox;

    TableSettingsService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            ChatMessageWriter chatMessages, Outbox outbox) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.chatMessages = chatMessages;
        this.outbox = outbox;
    }

    @Transactional
    public WriteOutcome update(Jwt jwt, UUID tableId, Changes changes, String key) {
        UUID userId = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        List<Settings> tables = jdbc.query("""
                SELECT hosts_only_bets, u2pick_enabled, polls_enabled, jackblack_enabled, holdem_enabled,
                       sports_modes_off, leagues_off
                FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> new Settings(rs.getBoolean("hosts_only_bets"), rs.getBoolean("u2pick_enabled"),
                rs.getBoolean("polls_enabled"), rs.getBoolean("jackblack_enabled"), rs.getBoolean("holdem_enabled"),
                List.of((String[]) rs.getArray("sports_modes_off").getArray()),
                List.of((String[]) rs.getArray("leagues_off").getArray())),
                tableId);
        if (tables.isEmpty()) throw Refusal.notFound("Table not found.");
        List<String> roles = jdbc.query("""
                SELECT role FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getString("role"), tableId, userId);
        if (roles.isEmpty()) throw Refusal.notFound("Table not found.");
        if (!roles.getFirst().equals("HOST")) throw Refusal.forbidden("Only the host can change table settings.");

        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "table.settings.update.v1",
                tableId + "|" + changes.hostsOnlyBets() + "|" + changes.u2pickEnabled() + "|" + changes.pollsEnabled()
                        + (changes.jackblackEnabled() == null ? "" : "|jackblack:" + changes.jackblackEnabled())
                        + (changes.holdemEnabled() == null ? "" : "|holdem:" + changes.holdemEnabled())
                        + (changes.sportsModesOff() == null ? "" : "|modesOff:" + changes.sportsModesOff())
                        + (changes.leaguesOff() == null ? "" : "|leaguesOff:" + changes.leaguesOff()),
                IdempotencyGuard.SuccessStatus.OK);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;

        Settings current = tables.getFirst();
        boolean hostsChanged = changes.hostsOnlyBets() != null
                && changes.hostsOnlyBets() != current.hostsOnlyBets();
        boolean u2pickChanged = changes.u2pickEnabled() != null
                && changes.u2pickEnabled() != current.u2pickEnabled();
        boolean pollsChanged = changes.pollsEnabled() != null
                && changes.pollsEnabled() != current.pollsEnabled();
        boolean jackblackChanged = changes.jackblackEnabled() != null
                && changes.jackblackEnabled() != current.jackblackEnabled();
        boolean holdemChanged = changes.holdemEnabled() != null
                && changes.holdemEnabled() != current.holdemEnabled();
        boolean modesChanged = changes.sportsModesOff() != null
                && !changes.sportsModesOff().equals(current.sportsModesOff());
        boolean leaguesChanged = changes.leaguesOff() != null
                && !changes.leaguesOff().equals(current.leaguesOff());
        if (hostsChanged || u2pickChanged || pollsChanged || jackblackChanged || holdemChanged || modesChanged
                || leaguesChanged) {
            jdbc.update("""
                    UPDATE tables SET hosts_only_bets = COALESCE(?, hosts_only_bets),
                        u2pick_enabled = COALESCE(?, u2pick_enabled), polls_enabled = COALESCE(?, polls_enabled),
                        jackblack_enabled = COALESCE(?, jackblack_enabled), holdem_enabled = COALESCE(?, holdem_enabled),
                        sports_modes_off = COALESCE(?::text[], sports_modes_off),
                        leagues_off = COALESCE(?::text[], leagues_off)
                    WHERE id = ?
                    """, changes.hostsOnlyBets(), changes.u2pickEnabled(), changes.pollsEnabled(),
                    changes.jackblackEnabled(), changes.holdemEnabled(), array(changes.sportsModesOff()),
                    array(changes.leaguesOff()), tableId);
            Settings after = new Settings(
                    changes.hostsOnlyBets() == null ? current.hostsOnlyBets() : changes.hostsOnlyBets(),
                    changes.u2pickEnabled() == null ? current.u2pickEnabled() : changes.u2pickEnabled(),
                    current.pollsEnabled(),
                    changes.jackblackEnabled() == null ? current.jackblackEnabled() : changes.jackblackEnabled(),
                    changes.holdemEnabled() == null ? current.holdemEnabled() : changes.holdemEnabled(),
                    changes.sportsModesOff() == null ? current.sportsModesOff() : changes.sportsModesOff(),
                    changes.leaguesOff() == null ? current.leaguesOff() : changes.leaguesOff());
            // The Bet types group switched as a whole gets one line in chat instead of one per type.
            String all = betTypesChangedTogether(current, after);
            if (all != null) {
                chatMessages.system(tableId, all);
                u2pickChanged = jackblackChanged = holdemChanged = modesChanged = leaguesChanged = false;
            }
            if (modesChanged) {
                for (var mode : BetTypes.SPORTS_MODES.entrySet()) {
                    boolean was = current.sportsModesOff().contains(mode.getKey());
                    boolean now = changes.sportsModesOff().contains(mode.getKey());
                    if (was != now) chatMessages.system(tableId, mode.getValue() + (now ? " turned off" : " turned on"));
                }
            }
            if (leaguesChanged) {
                for (String league : BetTypes.LEAGUES) {
                    boolean was = current.leaguesOff().contains(league);
                    boolean now = changes.leaguesOff().contains(league);
                    if (was != now) chatMessages.system(tableId, league + " bets turned " + (now ? "off" : "on"));
                }
            }
            if (holdemChanged) {
                chatMessages.system(tableId, changes.holdemEnabled() ? "Hold'em turned on" : "Hold'em turned off");
            }
            if (jackblackChanged) {
                chatMessages.system(tableId, changes.jackblackEnabled() ? "Jackblack turned on" : "Jackblack turned off");
            }
            if (hostsChanged) {
                chatMessages.system(tableId, changes.hostsOnlyBets()
                        ? "Only the host can propose new bets" : "Host-only bet proposals turned off");
            }
            if (u2pickChanged) {
                chatMessages.system(tableId, changes.u2pickEnabled()
                        ? "U2Pick custom bets turned on" : "U2Pick custom bets turned off");
            }
            if (pollsChanged) {
                chatMessages.system(tableId, changes.pollsEnabled() ? "Polls turned on" : "Polls turned off");
            }
            outbox.append(OutboxEvent.TABLE_SETTINGS_CHANGED, tableId, Map.of("tableId", tableId));
        }
        return WriteOutcome.DONE;
    }

    private static String array(List<String> values) {
        return values == null ? null : "{" + String.join(",", values) + "}";
    }

    /** Every bet type on, or every one off. */
    private static Boolean allBetTypes(Settings settings) {
        boolean allOn = settings.u2pickEnabled() && settings.jackblackEnabled() && settings.holdemEnabled()
                && settings.sportsModesOff().isEmpty() && settings.leaguesOff().isEmpty();
        boolean allOff = !settings.u2pickEnabled() && !settings.jackblackEnabled() && !settings.holdemEnabled()
                && settings.sportsModesOff().size() == BetTypes.SPORTS_MODES.size()
                && settings.leaguesOff().size() == BetTypes.LEAGUES.size();
        return allOn ? Boolean.TRUE : allOff ? Boolean.FALSE : null;
    }

    /** The chat line when a change turned every bet type on or off from a mix (more than one type moved), or null. */
    private static String betTypesChangedTogether(Settings before, Settings after) {
        Boolean now = allBetTypes(after);
        if (now == null || now.equals(allBetTypes(before))) return null;
        int moved = (before.u2pickEnabled() != after.u2pickEnabled() ? 1 : 0)
                + (before.jackblackEnabled() != after.jackblackEnabled() ? 1 : 0)
                + (before.holdemEnabled() != after.holdemEnabled() ? 1 : 0)
                + (int) BetTypes.SPORTS_MODES.keySet().stream()
                        .filter(m -> before.sportsModesOff().contains(m) != after.sportsModesOff().contains(m)).count()
                + (int) BetTypes.LEAGUES.stream()
                        .filter(l -> before.leaguesOff().contains(l) != after.leaguesOff().contains(l)).count();
        if (moved < 2) return null;
        return now ? "All bet types turned on" : "All bet types turned off";
    }

}

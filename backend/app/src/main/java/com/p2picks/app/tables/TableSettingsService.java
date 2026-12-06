package com.p2picks.app.tables;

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
    enum Outcome { UPDATED, REPLAYED, CONFLICT, UNAUTHORIZED, FORBIDDEN, NOT_FOUND }
    /**
     * {@code jackblackAccess} and {@code holdemAccess}: who may propose that card game, {@code hosts}, {@code everyone}
     * or {@code off}. {@code sportsModesOff} and {@code leaguesOff}: the sports modes and leagues turned off, in
     * {@link BetTypes} order, each replacing the table's list. Null leaves a setting as it is.
     */
    record Changes(Boolean hostsOnlyBets, Boolean u2pickEnabled, Boolean pollsEnabled, String jackblackAccess,
            String holdemAccess, List<String> sportsModesOff, List<String> leaguesOff) {
        Changes(Boolean hostsOnlyBets, Boolean u2pickEnabled, Boolean pollsEnabled) {
            this(hostsOnlyBets, u2pickEnabled, pollsEnabled, null, null, null, null);
        }

        Changes(Boolean hostsOnlyBets, Boolean u2pickEnabled, Boolean pollsEnabled, String jackblackAccess,
                String holdemAccess) {
            this(hostsOnlyBets, u2pickEnabled, pollsEnabled, jackblackAccess, holdemAccess, null, null);
        }
    }
    private record Settings(boolean hostsOnlyBets, boolean u2pickEnabled, boolean pollsEnabled,
            String jackblackAccess, String holdemAccess, List<String> sportsModesOff, List<String> leaguesOff) {}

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
    public Outcome update(Jwt jwt, UUID tableId, Changes changes, String key) {
        UUID userId = UUID.fromString(jwt.getSubject());
        if (!authentication.lockActive(jwt)) return Outcome.UNAUTHORIZED;
        authentication.requireUnexpired(jwt);
        List<Settings> tables = jdbc.query("""
                SELECT hosts_only_bets, u2pick_enabled, polls_enabled, jackblack_access, holdem_access,
                       sports_modes_off, leagues_off
                FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> new Settings(rs.getBoolean("hosts_only_bets"), rs.getBoolean("u2pick_enabled"),
                rs.getBoolean("polls_enabled"), rs.getString("jackblack_access"), rs.getString("holdem_access"),
                List.of((String[]) rs.getArray("sports_modes_off").getArray()),
                List.of((String[]) rs.getArray("leagues_off").getArray())),
                tableId);
        if (tables.isEmpty()) {
            authentication.requireUnexpired(jwt);
            return Outcome.NOT_FOUND;
        }
        List<String> roles = jdbc.query("""
                SELECT role FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getString("role"), tableId, userId);
        authentication.requireUnexpired(jwt);
        if (roles.isEmpty()) return Outcome.NOT_FOUND;
        if (!roles.getFirst().equals("HOST")) return Outcome.FORBIDDEN;

        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "table.settings.update.v1",
                tableId + "|" + changes.hostsOnlyBets() + "|" + changes.u2pickEnabled() + "|" + changes.pollsEnabled()
                        + (changes.jackblackAccess() == null ? "" : "|" + changes.jackblackAccess())
                        + (changes.holdemAccess() == null ? "" : "|holdem:" + changes.holdemAccess())
                        + (changes.sportsModesOff() == null ? "" : "|modesOff:" + changes.sportsModesOff())
                        + (changes.leaguesOff() == null ? "" : "|leaguesOff:" + changes.leaguesOff()),
                IdempotencyGuard.SuccessStatus.OK);
        authentication.requireUnexpired(jwt);
        if (claim == IdempotencyGuard.Claim.CONFLICT) return Outcome.CONFLICT;
        if (claim == IdempotencyGuard.Claim.REPLAY) return Outcome.REPLAYED;

        Settings current = tables.getFirst();
        boolean hostsChanged = changes.hostsOnlyBets() != null
                && changes.hostsOnlyBets() != current.hostsOnlyBets();
        boolean u2pickChanged = changes.u2pickEnabled() != null
                && changes.u2pickEnabled() != current.u2pickEnabled();
        boolean pollsChanged = changes.pollsEnabled() != null
                && changes.pollsEnabled() != current.pollsEnabled();
        boolean jackblackChanged = changes.jackblackAccess() != null
                && !changes.jackblackAccess().equals(current.jackblackAccess());
        boolean holdemChanged = changes.holdemAccess() != null
                && !changes.holdemAccess().equals(current.holdemAccess());
        boolean modesChanged = changes.sportsModesOff() != null
                && !changes.sportsModesOff().equals(current.sportsModesOff());
        boolean leaguesChanged = changes.leaguesOff() != null
                && !changes.leaguesOff().equals(current.leaguesOff());
        if (hostsChanged || u2pickChanged || pollsChanged || jackblackChanged || holdemChanged || modesChanged
                || leaguesChanged) {
            jdbc.update("""
                    UPDATE tables SET hosts_only_bets = COALESCE(?, hosts_only_bets),
                        u2pick_enabled = COALESCE(?, u2pick_enabled), polls_enabled = COALESCE(?, polls_enabled),
                        jackblack_access = COALESCE(?, jackblack_access), holdem_access = COALESCE(?, holdem_access),
                        sports_modes_off = COALESCE(?::text[], sports_modes_off),
                        leagues_off = COALESCE(?::text[], leagues_off)
                    WHERE id = ?
                    """, changes.hostsOnlyBets(), changes.u2pickEnabled(), changes.pollsEnabled(),
                    changes.jackblackAccess(), changes.holdemAccess(), array(changes.sportsModesOff()),
                    array(changes.leaguesOff()), tableId);
            Settings after = new Settings(
                    changes.hostsOnlyBets() == null ? current.hostsOnlyBets() : changes.hostsOnlyBets(),
                    changes.u2pickEnabled() == null ? current.u2pickEnabled() : changes.u2pickEnabled(),
                    current.pollsEnabled(),
                    changes.jackblackAccess() == null ? current.jackblackAccess() : changes.jackblackAccess(),
                    changes.holdemAccess() == null ? current.holdemAccess() : changes.holdemAccess(),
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
                chatMessages.system(tableId, switch (changes.holdemAccess()) {
                    case "hosts" -> "Only hosts can propose Hold'em";
                    case "off" -> "Hold'em turned off";
                    default -> "Anyone can propose Hold'em";
                });
            }
            if (jackblackChanged) {
                chatMessages.system(tableId, switch (changes.jackblackAccess()) {
                    case "hosts" -> "Only hosts can propose Jackblack";
                    case "off" -> "Jackblack turned off";
                    default -> "Anyone can propose Jackblack";
                });
            }
            if (hostsChanged) {
                chatMessages.system(tableId, changes.hostsOnlyBets()
                        ? "Only hosts can propose new bets" : "Host-only bet proposals turned off");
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
        authentication.requireUnexpired(jwt);
        return Outcome.UPDATED;
    }

    private static String array(List<String> values) {
        return values == null ? null : "{" + String.join(",", values) + "}";
    }

    /** Every bet type on (card games open to everyone), or every one off. */
    private static Boolean allBetTypes(Settings settings) {
        boolean allOn = settings.u2pickEnabled() && settings.jackblackAccess().equals("everyone")
                && settings.holdemAccess().equals("everyone") && settings.sportsModesOff().isEmpty()
                && settings.leaguesOff().isEmpty();
        boolean allOff = !settings.u2pickEnabled() && settings.jackblackAccess().equals("off")
                && settings.holdemAccess().equals("off")
                && settings.sportsModesOff().size() == BetTypes.SPORTS_MODES.size()
                && settings.leaguesOff().size() == BetTypes.LEAGUES.size();
        return allOn ? Boolean.TRUE : allOff ? Boolean.FALSE : null;
    }

    /** The chat line when a change turned every bet type on or off from a mix (more than one type moved), or null. */
    private static String betTypesChangedTogether(Settings before, Settings after) {
        Boolean now = allBetTypes(after);
        if (now == null || now.equals(allBetTypes(before))) return null;
        int moved = (before.u2pickEnabled() != after.u2pickEnabled() ? 1 : 0)
                + (before.jackblackAccess().equals(after.jackblackAccess()) ? 0 : 1)
                + (before.holdemAccess().equals(after.holdemAccess()) ? 0 : 1)
                + (int) BetTypes.SPORTS_MODES.keySet().stream()
                        .filter(m -> before.sportsModesOff().contains(m) != after.sportsModesOff().contains(m)).count()
                + (int) BetTypes.LEAGUES.stream()
                        .filter(l -> before.leaguesOff().contains(l) != after.leaguesOff().contains(l)).count();
        if (moved < 2) return null;
        return now ? "All bet types turned on" : "All bet types turned off";
    }

}

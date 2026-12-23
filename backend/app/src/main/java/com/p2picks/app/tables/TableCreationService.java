package com.p2picks.app.tables;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.MembershipLimits;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.security.MutationAuthentication;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TableCreationService {
    private static final String CREATE = "table.create.v1";
    private static final String ADD = "table.members.add.v1";

    record MemberOutcome(UUID userId, String outcome) {}
    record Result(WriteOutcome outcome, UUID tableId, List<MemberOutcome> members) {}

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final ObjectMapper json;
    private final ChatMessageWriter chatMessages;
    private final Outbox outbox;

    TableCreationService(JdbcTemplate jdbc, MutationAuthentication authentication,
            IdempotencyGuard idempotency, ObjectMapper json, ChatMessageWriter chatMessages, Outbox outbox) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.json = json;
        this.chatMessages = chatMessages;
        this.outbox = outbox;
    }

    @Transactional
    public Result create(Jwt jwt, String key, String name, String emoji, int startingPointsCents,
                         List<UUID> requested) {
        UUID actor = UUID.fromString(jwt.getSubject());
        Map<UUID, String> statuses = authentication.lockActiveWithTargets(jwt, requested);
        String canonical = name.length() + ":" + name + emoji.length() + ":" + emoji + startingPointsCents + ":"
                + requested;
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, CREATE, canonical,
                IdempotencyGuard.SuccessStatus.CREATED);
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            UUID tableId = idempotency.responseReference(actor, key, CREATE);
            String role = lockTableAndRole(tableId, actor);
            if (role == null) throw Refusal.notFound("Table not found.");
            List<MemberOutcome> outcomes = readOutcomes(actor, key, CREATE);
            return new Result(WriteOutcome.DONE, tableId, outcomes);
        }

        // A new table counts toward the creator's limit; a replay above didn't create one.
        if (MembershipLimits.tables(jdbc, actor) >= MembershipLimits.TABLES_PER_USER) {
            throw new Refusal(409, "table_limit", MembershipLimits.TABLE_LIMIT_MESSAGE);
        }
        UUID tableId = UUID.randomUUID();
        insertTable(jdbc, tableId, name, emoji, startingPointsCents);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", tableId, actor);
        outbox.append(OutboxEvent.TABLE_CREATED, tableId, Map.of("tableId", tableId));
        chatMessages.system(tableId, "Table created");
        List<MemberOutcome> outcomes = addRequested(tableId, actor, requested, statuses);
        idempotency.saveResponseReference(actor, key, CREATE, tableId);
        idempotency.saveResponseData(actor, key, CREATE, writeOutcomes(outcomes));
        return new Result(WriteOutcome.DONE, tableId, outcomes);
    }

    @Transactional
    public Result add(Jwt jwt, UUID tableId, String key, List<UUID> requested) {
        UUID actor = UUID.fromString(jwt.getSubject());
        Map<UUID, String> statuses = authentication.lockActiveWithTargets(jwt, requested);
        String role = lockTableAndRole(tableId, actor);
        if (role == null) throw Refusal.notFound("Table not found.");
        if (!role.equals("HOST")) throw Refusal.forbidden("Only the host can add members.");
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, ADD, tableId + "|" + requested,
                IdempotencyGuard.SuccessStatus.OK);
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            List<MemberOutcome> outcomes = readOutcomes(actor, key, ADD);
            return new Result(WriteOutcome.DONE, tableId, outcomes);
        }
        List<MemberOutcome> outcomes = addRequested(tableId, actor, requested, statuses);
        idempotency.saveResponseData(actor, key, ADD, writeOutcomes(outcomes));
        return new Result(WriteOutcome.DONE, tableId, outcomes);
    }

    private String lockTableAndRole(UUID tableId, UUID actor) {
        List<UUID> tables = jdbc.query("""
                SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), tableId);
        if (tables.isEmpty()) return null;
        List<String> roles = jdbc.query("""
                SELECT role FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getString("role"), tableId, actor);
        return roles.isEmpty() ? null : roles.getFirst();
    }

    private List<MemberOutcome> addRequested(UUID tableId, UUID actor, List<UUID> requested,
            Map<UUID, String> statuses) {
        List<MemberOutcome> outcomes = new ArrayList<>();
        boolean added = false;
        for (UUID target : requested) {
            String outcome = "not_added";
            String status = statuses.get(target);
            boolean frozen = "FROZEN".equals(status);
            if (!actor.equals(target) && ("ACTIVE".equals(status) || frozen)) {
                // A request past its lifetime no longer stands in the way of a new one.
                MembershipLimits.expireLapsed(jdbc, tableId, target);
                // 'none' when they can't be asked at all (already here, already asked: waiting, or declined from this
                // host within its 30 days, a block either way, or they don't follow the host); else their own
                // setting for the host: open, request or closed.
                List<String> modes = jdbc.query("""
                        SELECT CASE
                            WHEN EXISTS (SELECT 1 FROM table_members WHERE table_id = ? AND user_id = ?)
                              OR EXISTS (SELECT 1 FROM table_invites
                                  WHERE table_id = ? AND user_id = ? AND status = 'PENDING')
                              OR EXISTS (SELECT 1 FROM table_invites
                                  WHERE table_id = ? AND user_id = ? AND from_id = ? AND status = 'DECLINED'
                                    AND created_at > now() - make_interval(days => ?))
                              OR EXISTS (SELECT 1 FROM blocks WHERE
                                  (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?))
                              OR NOT EXISTS (SELECT 1 FROM follows WHERE follower_id = ? AND followee_id = ?)
                            THEN 'none'
                            WHEN EXISTS (SELECT 1 FROM follows WHERE follower_id = ? AND followee_id = ?)
                            THEN COALESCE((SELECT friends FROM invite_preferences WHERE user_id = ?), 'open')
                            ELSE COALESCE((SELECT following FROM invite_preferences WHERE user_id = ?), 'request')
                        END AS mode
                        """, (rs, row) -> rs.getString("mode"),
                        tableId, target, tableId, target, tableId, target, actor, MembershipLimits.REQUEST_DAYS,
                        actor, target, target, actor, target, actor, actor, target, target, target);
                String mode = modes.getFirst();
                if (!mode.equals("none")) {
                    // A follower who could be asked. A Closed setting, a frozen account and their own limits (at their
                    // table limit, or for a request a full request list) all answer not_accepting, so a host can't
                    // tell a freeze or a limit from the setting (owner decision, 2026-12-22). A full table is the
                    // host's own to see: not_added. Counted under the table and user locks.
                    if (frozen || mode.equals("closed")
                            || MembershipLimits.tables(jdbc, target) >= MembershipLimits.TABLES_PER_USER
                            || mode.equals("request")
                                    && MembershipLimits.waitingRequests(jdbc, target) >= MembershipLimits.WAITING_REQUESTS) {
                        mode = "not_accepting";
                    } else if (MembershipLimits.members(jdbc, tableId) >= MembershipLimits.MEMBERS_PER_TABLE) {
                        mode = "none";
                    }
                }
                if (mode.equals("open")) {
                    jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')",
                            tableId, target);
                    outbox.append(OutboxEvent.TABLE_MEMBER_JOINED, tableId,
                            Map.of("tableId", tableId, "userId", target));
                    outcome = "added";
                    added = true;
                } else if (mode.equals("request")) {
                    UUID inviteId = UUID.randomUUID();
                    jdbc.update("""
                            INSERT INTO table_invites (id, table_id, from_id, user_id, status)
                            VALUES (?, ?, ?, ?, 'PENDING')
                            """, inviteId, tableId, actor, target);
                    outbox.append(OutboxEvent.TABLE_INVITATION_CREATED, target,
                            Map.of("invitationId", inviteId));
                    outcome = "invited";
                } else if (mode.equals("not_accepting")) {
                    outcome = "not_accepting";
                }
            }
            outcomes.add(new MemberOutcome(target, outcome));
        }
        if (added) chatMessages.system(tableId, "Members were added to the table");
        return List.copyOf(outcomes);
    }

    private String writeOutcomes(List<MemberOutcome> outcomes) {
        try {
            return json.writeValueAsString(outcomes);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize membership outcomes", exception);
        }
    }

    private List<MemberOutcome> readOutcomes(UUID actor, String key, String operation) {
        try {
            return List.copyOf(Arrays.asList(json.readValue(idempotency.responseData(actor, key, operation),
                    MemberOutcome[].class)));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot deserialize membership outcomes", exception);
        }
    }

    private static Result failure(WriteOutcome outcome) {
        return new Result(outcome, null, List.of());
    }

    private static void insertTable(JdbcTemplate jdbc, UUID tableId, String name, String emoji, int startCents) {
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, ?, ?, ?)", tableId, name,
                emoji, startCents);
    }
}

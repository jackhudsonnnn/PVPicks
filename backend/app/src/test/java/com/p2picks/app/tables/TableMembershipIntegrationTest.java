package com.p2picks.app.tables;

import com.p2picks.app.common.Refusal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.p2picks.app.common.WriteOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.social.InvitationResponseService;
import com.p2picks.app.social.SocialMutationService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

class TableMembershipIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private InvitationResponseService invitationResponses;

    @Autowired
    private SocialMutationService socialMutations;

    @Autowired
    private TableArchiveService tableArchives;

    @Autowired
    private TableCreationService tableCreation;

    @Autowired
    private TableHostService tableHosts;


    @Test
    void tableReadsEnforceMembershipAndRedactHostOnlyData() throws Exception {
        UUID host = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID limited = UUID.randomUUID();
        UUID admin = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'tablehost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'tablemember', 1, 'PLAYER', 'ACTIVE'),
                (?, 'tablelimited', 1, 'PLAYER', 'ACTIVE'),
                (?, 'tableadmin', 1, 'ADMIN', 'ACTIVE')
                """, host, member, limited, admin);
        UUID table = UUID.randomUUID();
        UUID archived = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO tables (id, name, emoji, starting_points_cents)
                VALUES (?, 'Visible', 'T', 1000000),
                       (?, 'Archived', 'T', 1000000),
                       (?, 'Other', 'T', 1000000)
                """, table, archived, source);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role, can_bet, can_text, can_react)
                VALUES (?, ?, 'HOST', true, true, true),
                       (?, ?, 'MEMBER', true, false, false),
                       (?, ?, 'MEMBER', false, true, true),
                       (?, ?, 'HOST', true, true, true),
                       (?, ?, 'HOST', true, true, true)
                """, table, host, table, member, table, limited, archived, host, source, admin);
        jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", archived);
        jdbc.update("INSERT INTO table_archive_members (table_id, user_id) VALUES (?, ?)", archived, host);
        jdbc.update("""
                INSERT INTO table_invites (id, table_id, from_id, user_id, status)
                VALUES (?, ?, ?, ?, 'PENDING')
                """, UUID.randomUUID(), source, admin, member);
        UUID bet = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices,
                                  wager_cents, locks_at)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'Question?', '["Yes","No"]'::jsonb,
                        100, now() + interval '1 day')
                """, bet, table, host);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", bet, limited);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes')", bet, limited);

        mvc.perform(get("/tables")).andExpect(status().isUnauthorized());
        Cookie hostSession = loginAs("tablehost");
        Cookie memberSession = loginAs("tablemember");
        Cookie adminSession = loginAs("tableadmin");
        MvcResult hostList = mvc.perform(get("/tables").cookie(hostSession)).andExpect(status().isOk()).andReturn();
        assertThat(hostList.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode hostTables = json.readTree(hostList.getResponse().getContentAsString());
        assertThat(hostTables.size()).isEqualTo(1);
        JsonNode summary = hostTables.get(0);
        assertThat(OpenApiSchemas.load("TableSummary").validate(summary)).isEmpty();
        assertThat(summary.path("id").asText()).isEqualTo(table.toString());
        assertThat(summary.path("host").asBoolean()).isTrue();
        assertThat(summary.path("memberCount").asInt()).isEqualTo(jdbc.queryForObject(
                "SELECT count(*) FROM table_members WHERE table_id = ?", Integer.class, table));
        assertThat(summary.path("memberPreview").size()).isBetween(1, 4);
        assertThat(summary.has("memberIds")).as("lists never carry whole member lists").isFalse();
        assertThat(summary.has("disabledPermissions")).as("other members' permissions stay on the table").isFalse();
        assertThat(summary.path("myDisabledPermissions").isEmpty()).isTrue();
        assertThat(summary.path("hostsOnlyBets").asBoolean()).as("the game page greys hosts-only tables").isEqualTo(
                jdbc.queryForObject("SELECT hosts_only_bets FROM tables WHERE id = ?", Boolean.class, table));
        java.time.Instant lastBet = jdbc.queryForObject("SELECT max(created_at) FROM bets WHERE table_id = ?",
                java.sql.Timestamp.class, table).toInstant();
        assertThat(java.time.Instant.parse(summary.path("lastBetAt").asText()))
                .as("the most recent bet, for ordering the list").isEqualTo(lastBet);
        assertThat(java.time.Instant.parse(summary.path("joinedAt").asText())).isEqualTo(jdbc.queryForObject(
                "SELECT joined_at FROM table_members m JOIN users u ON u.id = m.user_id"
                        + " WHERE m.table_id = ? AND u.username = 'tablehost'",
                java.sql.Timestamp.class, table).toInstant());
        JsonNode limitedSummary = json.readTree(mvc.perform(get("/tables").cookie(loginAs("tablelimited")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get(0);
        assertThat(limitedSummary.path("betting").path("pickReason").asText()).as("your own betting switch")
                .isEqualTo("The host turned off betting for you at this table.");
        assertThat(limitedSummary.path("host").asBoolean()).isFalse();

        JsonNode hostTable = json.readTree(mvc.perform(get("/tables/" + table).cookie(hostSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Table").validate(hostTable)).isEmpty();
        assertThat(hostTable.path("disabledPermissions").path(member.toString()).toString())
                .isEqualTo("[\"text\",\"react\"]");
        assertThat(hostTable.path("disabledPermissions").path(limited.toString()).toString())
                .isEqualTo("[\"bets\"]");
        assertThat(hostTable.path("hostId").asText()).isEqualTo(host.toString());
        assertThat(hostTable.has("participants")).isFalse();
        assertThat(hostTable.has("picks")).isFalse();
        mvc.perform(get("/tables/" + archived).cookie(hostSession)).andExpect(status().isNotFound());

        MvcResult memberGet = mvc.perform(get("/tables/" + table).cookie(memberSession))
                .andExpect(status().isOk()).andReturn();
        assertThat(memberGet.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode memberTable = json.readTree(memberGet.getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Table").validate(memberTable)).isEmpty();
        assertThat(memberTable.path("disabledPermissions").path(member.toString()).toString())
                .isEqualTo("[\"text\",\"react\"]");
        assertThat(memberTable.path("disabledPermissions").has(limited.toString())).isFalse();
        mvc.perform(get("/tables/" + source).cookie(memberSession)).andExpect(status().isNotFound());
        mvc.perform(get("/tables/" + table).cookie(adminSession)).andExpect(status().isForbidden());
        mvc.perform(get("/tables/" + source).cookie(adminSession)).andExpect(status().isForbidden());
        mvc.perform(get("/tables/" + UUID.randomUUID()).cookie(memberSession)).andExpect(status().isNotFound());

        jdbc.update("UPDATE table_members SET role = 'MEMBER' WHERE table_id = ? AND user_id = ?", table, host);
        jdbc.update("""
                UPDATE table_members SET role = 'HOST', can_text = true, can_react = true
                WHERE table_id = ? AND user_id = ?
                """, table, member);
        JsonNode promoted = json.readTree(mvc.perform(get("/tables/" + table).cookie(memberSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(promoted.path("disabledPermissions").has(limited.toString())).isTrue();
        jdbc.update("""
                UPDATE table_members SET role = 'MEMBER', can_text = false
                WHERE table_id = ? AND user_id = ?
                """, table, member);
        jdbc.update("UPDATE table_members SET role = 'HOST' WHERE table_id = ? AND user_id = ?", table, host);
        JsonNode demoted = json.readTree(mvc.perform(get("/tables/" + table).cookie(memberSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(demoted.path("disabledPermissions").has(limited.toString())).isFalse();
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, member);
        mvc.perform(get("/tables/" + table).cookie(memberSession)).andExpect(status().isNotFound());
        JsonNode memberTables = json.readTree(mvc.perform(get("/tables").cookie(memberSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(memberTables.isEmpty()).isTrue();
        jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE user_id = ?", member);
        mvc.perform(get("/tables").cookie(memberSession)).andExpect(status().isUnauthorized());
    }

    @Test
    void memberSearchMatchesUsernamesInPagesForMembersOnly() throws Exception {
        UUID table = UUID.randomUUID();
        UUID viewer = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'msviewer', 1, 'PLAYER', 'ACTIVE'), (?, 'msoutsider', 1, 'PLAYER', 'ACTIVE')
                """, viewer, outsider);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Search', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, viewer);
        List<UUID> pickers = new java.util.ArrayList<>();
        for (int i = 0; i < 55; i++) {
            UUID id = UUID.randomUUID();
            pickers.add(id);
            jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')",
                    id, "mspick" + String.format("%02d", i));
            jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, id);
        }
        UUID stranger = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, 'mspicknot', 1, 'PLAYER', 'ACTIVE')",
                stranger);
        Cookie session = loginAs("msviewer");
        String path = "/tables/" + table + "/members";

        JsonNode first = json.readTree(mvc.perform(get(path).param("q", "MSPICK").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(first.path("items").size()).isEqualTo(TableReadController.MEMBER_SEARCH_PAGE);
        assertThat(first.path("items").get(0).asText()).as("by username").isEqualTo(pickers.get(0).toString());
        assertThat(first.path("nextCursor").asText()).isEqualTo("mspick49");
        assertThat(first.toString()).as("members only").doesNotContain(stranger.toString());
        JsonNode second = json.readTree(mvc.perform(get(path).param("q", "mspick")
                        .param("cursor", first.path("nextCursor").asText()).cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(second.path("items").size()).isEqualTo(5);
        assertThat(second.path("nextCursor").isNull()).isTrue();
        JsonNode one = json.readTree(mvc.perform(get(path).param("q", "pick07").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(one.path("items").toString()).isEqualTo("[\"" + pickers.get(7) + "\"]");

        mvc.perform(get(path).param("q", "no spaces!").cookie(session)).andExpect(status().isBadRequest());
        mvc.perform(get(path).param("q", "mspick").cookie(loginAs("msoutsider"))).andExpect(status().isNotFound());
        mvc.perform(get(path).param("q", "mspick")).andExpect(status().isUnauthorized());
    }

    @Test
    void tableArchiveProtectsFinancialStateAndProvidesTimedFilteredReadOnlyChat() throws Exception {
        UUID host = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID former = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID message = UUID.randomUUID();
        UUID invite = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'archhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'archmember', 1, 'PLAYER', 'ACTIVE'),
                (?, 'archformer', 1, 'PLAYER', 'ACTIVE')
                """, host, member, former);
        jdbc.update("""
                INSERT INTO tables (id, name, emoji, starting_points_cents)
                VALUES (?, 'Archived', 'T', 1000000), (?, 'Other', 'T', 1000000)
                """, table, other);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, member);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, former);
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, former);
        jdbc.update("INSERT INTO chat_messages (id, table_id, kind, author_id, text) VALUES (?, ?, 'text', ?, 'Hello')",
                message, table, host);
        jdbc.update("""
                INSERT INTO table_invites (id, table_id, from_id, user_id, status)
                VALUES (?, ?, ?, ?, 'PENDING')
                """, invite, table, host, former);
        UUID bet = insertBet(table, member, host, "ACTIVE", false, true, 100, 0);
        Cookie hostSession = loginAs("archhost");
        Cookie memberSession = loginAs("archmember");
        Cookie formerSession = loginAs("archformer");
        Csrf csrf = csrf();
        String path = "/tables/" + table;
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, memberSession, csrf, "member", null))
                .andExpect(status().isForbidden());
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, formerSession, csrf, "former", null))
                .andExpect(status().isNotFound());
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "delete", null))
                .andExpect(status().isConflict());
        jdbc.update("UPDATE bets SET status = 'PENDING', locked_at = now() WHERE id = ?", bet);
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "delete", null))
                .andExpect(status().isConflict());
        // Resolved bets don't hold it up: only open ones do.
        jdbc.update("UPDATE bets SET status = 'SETTLED', closed_at = now() WHERE id = ?", bet);
        appendDelta(bet, table, member, host, -100);
        MvcResult success = mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "delete", null))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(success.getResponse().getHeader("Cache-Control")).contains("no-store");
        mvc.perform(get(path).cookie(hostSession)).andExpect(status().isNotFound());
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "delete", null))
                .andExpect(status().isNoContent());
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "new", null))
                .andExpect(status().isNotFound());
        JsonNode archiveList = json.readTree(mvc.perform(get("/tables/archives").cookie(memberSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(archiveList.size()).isEqualTo(1);
        assertThat(OpenApiSchemas.load("TableArchive").validate(archiveList.get(0))).isEmpty();
        assertThat(archiveList.get(0).path("id").asText()).isEqualTo(table.toString());
        assertThat(archiveList.get(0).path("name").asText()).isEqualTo("Archived");
        var archivedAt = java.time.Instant.parse(archiveList.get(0).path("archivedAt").asText());
        var expiresAt = java.time.Instant.parse(archiveList.get(0).path("expiresAt").asText());
        assertThat(java.time.Duration.between(archivedAt, expiresAt)).isEqualTo(java.time.Duration.ofDays(90));
        assertThat(json.readTree(mvc.perform(get("/tables/archives").cookie(formerSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isEmpty()).isTrue();
        // Deleting recorded everyone's final standing, posted as the chat's last card.
        assertThat(jdbc.queryForList("""
                SELECT net_cents FROM standings WHERE table_id = ? AND reason = 'closed' ORDER BY net_cents
                """, Long.class, table)).containsExactly(-100L, 100L);
        JsonNode archivedChat = chatWindow(table, memberSession, null, null).path("items");
        assertThat(archivedChat.size()).isEqualTo(2);
        assertThat(archivedChat.get(1).path("kind").asText()).isEqualTo("settlement");
        assertThat(archivedChat.get(1).path("sessionSummary").path("standings")).hasSize(2);
        mvc.perform(chatSendPost(table, memberSession, csrf, "archive-chat", "{\"kind\":\"text\",\"text\":\"No\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(keyedRequest(HttpMethod.PUT, "/messages/" + message + "/reaction", memberSession, csrf,
                "archive-reaction", "{\"emoji\":\"👍\"}")).andExpect(status().isNotFound());
        mvc.perform(get("/chat/" + table + "/messages").cookie(formerSession)).andExpect(status().isNotFound());
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", member, host);
        // The host's text is hidden by the block; the standings card isn't anyone's text, so it stays.
        assertThat(chatWindow(table, memberSession, null, null).path("items")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status FROM table_invites WHERE id = ?", String.class, invite))
                .isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bets WHERE id = ?", Integer.class, bet)).isEqualTo(1);
        jdbc.update("UPDATE tables SET archived_at = clock_timestamp() - interval '2159 hours' WHERE id = ?", table);
        mvc.perform(get("/chat/" + table + "/messages").cookie(memberSession)).andExpect(status().isOk());
        jdbc.update("UPDATE tables SET archived_at = clock_timestamp() - interval '2160 hours' WHERE id = ?", table);
        mvc.perform(get("/chat/" + table + "/messages").cookie(memberSession)).andExpect(status().isNotFound());
        assertThat(json.readTree(mvc.perform(get("/tables/archives").cookie(memberSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isEmpty()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE id = ?", Integer.class, message))
                .isEqualTo(1);
    }

    @Test
    void tableArchiveRejectsMembershipRaceAndRollsBackOnExpiry() throws Exception {
        UUID host = UUID.randomUUID();
        UUID added = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'archracehost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'archracemember', 1, 'PLAYER', 'ACTIVE')
                """, host, added);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Race', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, host);
        Jwt validated = decoder.decode(loginAs("archracehost").getValue());
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var blocker = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, host);
                locked.countDown();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, added);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var archive = executor.submit(() -> tableArchives.archive(validated, table, "race"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                            AND query LIKE 'SELECT id, status FROM users WHERE id = ANY%')
                        """, Boolean.class));
                if (!waiting) Thread.sleep(25);
            }
            assertThat(waiting).isTrue();
            release.countDown();
            blocker.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> archive.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(TableArchiveService.MembershipChanged.class);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        verifyMutationExpiry(validated, "table_archive_members", jwt -> tableArchives.archive(jwt, table, "archive-expiry"));
        assertThat(jdbc.queryForObject("SELECT archived_at IS NULL FROM tables WHERE id = ?",
                Boolean.class, table)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_archive_members WHERE table_id = ?",
                Integer.class, table)).isZero();
        assertThat(eventCount(null, table)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM http_idempotency WHERE user_id = ?",
                Integer.class, host)).isZero();
    }

    @Test
    void memberRemovalWaitsForTheirOpenBetsRecordsTheirStandingAndReplaysWithoutRemovingAgain() throws Exception {
        UUID host = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID bet = UUID.randomUUID();
        UUID invite = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'rmhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'rmtarget', 1, 'PLAYER', 'ACTIVE'),
                (?, 'rmoutside', 1, 'PLAYER', 'ACTIVE')
                """, host, target, outsider);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Removal', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, target);
        Cookie hostSession = loginAs("rmhost");
        Cookie targetSession = loginAs("rmtarget");
        Cookie outsideSession = loginAs("rmoutside");
        Csrf csrf = csrf();
        String path = "/tables/" + table + "/members/" + target;
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, outsideSession, csrf, "outside", null))
                .andExpect(status().isNotFound());
        mvc.perform(request(HttpMethod.DELETE, path).cookie(hostSession, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token()))
                .andExpect(status().isBadRequest());
        mvc.perform(keyedRequest(HttpMethod.DELETE, "/tables/" + table + "/members/" + host, targetSession, csrf,
                "non-host", null)).andExpect(status().isForbidden());
        jdbc.update("""
                INSERT INTO table_invites (id, table_id, from_id, user_id, status)
                VALUES (?, ?, ?, ?, 'PENDING')
                """, invite, table, outsider, target);
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents, locks_at)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'Question?', '["Yes","No"]'::jsonb, 100, now())
                """, bet, table, target);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", bet, target);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes')", bet, target);
        MvcResult blocked = mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "remove", null))
                .andExpect(status().isConflict()).andReturn();
        assertThat(json.readTree(blocked.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("member_removal_open_bets");
        assertThat(json.readTree(blocked.getResponse().getContentAsString()).path("message").asText())
                .isEqualTo("They're still in a bet here that's open or in play. Try again once it ends.");
        jdbc.update("UPDATE bets SET status = 'PENDING', locked_at = now() WHERE id = ?", bet);
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "remove", null))
                .andExpect(status().isConflict());
        // Their result is in: it goes into the standing recorded as they're removed (up 1, from the host).
        jdbc.update("UPDATE bets SET status = 'SETTLED', closed_at = now() WHERE id = ?", bet);
        appendDelta(bet, table, target, host, 100);
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents,
                                  locks_at, status, locked_at)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'For fun?', '["Yes","No"]'::jsonb, 0,
                        now(), 'SETTLED', now()),
                       (?, ?, ?, 'u2pick', '{}'::jsonb, 'Washed?', '["Yes","No"]'::jsonb, 100,
                        now(), 'WASHED', now())
                """, UUID.randomUUID(), table, host, UUID.randomUUID(), table, host);
        jdbc.update("INSERT INTO chat_read_positions (table_id, user_id, last_read_order) VALUES (?, ?, 1)", table, target);
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "remove", null))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND user_id = ?",
                Integer.class, table, target)).isZero();
        assertThat(jdbc.queryForMap("""
                SELECT host_id, reason, net_cents, settled_at FROM standings WHERE table_id = ? AND user_id = ?
                """, table, target)).containsEntry("host_id", host).containsEntry("reason", "removed")
                .containsEntry("net_cents", 100L).containsEntry("settled_at", null);
        assertThat(jdbc.queryForObject("SELECT status FROM table_invites WHERE id = ?", String.class, invite))
                .isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT choice FROM picks WHERE bet_id = ? AND user_id = ?",
                String.class, bet, target)).isEqualTo("Yes");
        assertThat(jdbc.queryForObject("SELECT last_read_order FROM chat_read_positions WHERE table_id = ? AND user_id = ?",
                Long.class, table, target)).isEqualTo(1L);
        mvc.perform(get("/tables/" + table).cookie(targetSession)).andExpect(status().isNotFound());
        mvc.perform(get("/chat/" + table + "/messages").cookie(targetSession)).andExpect(status().isNotFound());
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "remove", null))
                .andExpect(status().isNoContent());
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, target);
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "remove", null))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND user_id = ?",
                Integer.class, table, target)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ?", Integer.class, table))
                .isEqualTo(1);
        assertThat(events("table.member.removed.v1", table).stream().filter(event ->
                event.path("payload").path("removedUserId").asText().equals(target.toString()))).hasSize(1);
        jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", target);
        mvc.perform(keyedRequest(HttpMethod.DELETE, path, hostSession, csrf, "remove-frozen", null))
                .andExpect(status().isNoContent());
    }

    @Test
    void leavingWaitsForYourOwnOpenBetsAndAHostLeavingHandsTheTableToTheMostSenior() throws Exception {
        UUID host = UUID.randomUUID();
        UUID senior = UUID.randomUUID();
        UUID junior = UUID.randomUUID();
        UUID frozen = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID bet = UUID.randomUUID();
        UUID invite = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'lvhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'lvsenior', 1, 'PLAYER', 'ACTIVE'),
                (?, 'lvjunior', 1, 'PLAYER', 'ACTIVE'),
                (?, 'lvfrozen', 1, 'PLAYER', 'FROZEN')
                """, host, senior, junior, frozen);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Leaving', 'T', 1000000)", table);
        // The frozen member joined first, so seniority skips them for the most senior active player.
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role, joined_at, can_text) VALUES
                (?, ?, 'HOST', now() - interval '4 days', true),
                (?, ?, 'MEMBER', now() - interval '5 days', true),
                (?, ?, 'MEMBER', now() - interval '3 days', false),
                (?, ?, 'MEMBER', now() - interval '2 days', true)
                """, table, host, table, frozen, table, senior, table, junior);
        Cookie hostSession = loginAs("lvhost");
        Cookie seniorSession = loginAs("lvsenior");
        Cookie juniorSession = loginAs("lvjunior");
        Csrf csrf = csrf();
        String hostLeave = "/tables/" + table + "/members/" + host;
        String juniorLeave = "/tables/" + table + "/members/" + junior;

        JsonNode hostView = json.readTree(mvc.perform(get("/tables/" + table).cookie(hostSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Table").validate(hostView)).isEmpty();
        assertThat(hostView.path("hostId").asText()).isEqualTo(host.toString());
        assertThat(hostView.path("nextHostId").asText()).as("the most senior active player").isEqualTo(senior.toString());
        JsonNode memberView = json.readTree(mvc.perform(get("/tables/" + table).cookie(juniorSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(memberView.has("nextHostId")).as("the host's alone").isFalse();

        // Your own open bet holds you here.
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents, locks_at)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'Question?', '["Yes","No"]'::jsonb, 100, now())
                """, bet, table, senior);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?)", bet, senior, bet, junior);
        MvcResult blocked = mvc.perform(keyedRequest(HttpMethod.DELETE, juniorLeave, juniorSession, csrf, "leave",
                null)).andExpect(status().isConflict()).andReturn();
        assertThat(json.readTree(blocked.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("member_leave_open_bets");
        assertThat(json.readTree(blocked.getResponse().getContentAsString()).path("message").asText())
                .isEqualTo("You're still in a bet here that's open or in play. Leave once it ends.");
        jdbc.update("UPDATE bets SET status = 'SETTLED', locked_at = now(), closed_at = now() WHERE id = ?", bet);

        jdbc.update("""
                INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')
                """, invite, table, host, frozen);
        mvc.perform(keyedRequest(HttpMethod.DELETE, juniorLeave, juniorSession, csrf, "leave", null))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND user_id = ?",
                Integer.class, table, junior)).isZero();
        // A retry replays though they're gone.
        mvc.perform(keyedRequest(HttpMethod.DELETE, juniorLeave, juniorSession, csrf, "leave", null))
                .andExpect(status().isNoContent());

        mvc.perform(keyedRequest(HttpMethod.DELETE, hostLeave, hostSession, csrf, "leave", null))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("""
                SELECT role = 'HOST' AND can_text FROM table_members WHERE table_id = ? AND user_id = ?
                """, Boolean.class, table, senior)).as("the new host gets every permission").isTrue();
        // Both standings are recorded even though they're all even; the leaving host's is with the new host.
        assertThat(jdbc.queryForList("""
                SELECT user_id::text || ':' || host_id::text || ':' || reason || ':' || net_cents FROM standings
                WHERE table_id = ?
                """, String.class, table)).containsExactlyInAnyOrder(junior + ":" + host + ":left:0",
                host + ":" + senior + ":left:0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND user_id = ?",
                Integer.class, table, host)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM table_invites WHERE id = ?", String.class, invite))
                .isEqualTo("CANCELLED");
        JsonNode chat = json.readTree(mvc.perform(get("/chat/" + table + "/messages").cookie(seniorSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(chat.path("items").findValuesAsText("text"))
                .containsExactly("lvjunior left", "lvsenior is now the host", "lvhost left");

        JsonNode seniorView = json.readTree(mvc.perform(get("/tables/" + table).cookie(seniorSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(seniorView.has("nextHostId")).as("only a frozen member is left").isFalse();
        MvcResult last = mvc.perform(keyedRequest(HttpMethod.DELETE, "/tables/" + table + "/members/" + senior,
                seniorSession, csrf, "leave", null)).andExpect(status().isConflict()).andReturn();
        assertThat(json.readTree(last.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("member_leave_last");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND role = 'HOST'",
                Integer.class, table)).isEqualTo(1);
    }

    @Test
    void handingOverMovesTheOneHostRoleCancelsInvitesAndAttributesChatSafely() throws Exception {
        UUID actor = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID frozen = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID invite = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'hostactor', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hosttarget', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostfrozen', 1, 'PLAYER', 'FROZEN'),
                (?, 'hostoutsider', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostinvitee', 1, 'PLAYER', 'ACTIVE')
                """, actor, target, frozen, outsider, recipient);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Hosts', 'T', 1000000)", table);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role, can_text, can_react)
                VALUES (?, ?, 'HOST', true, true), (?, ?, 'MEMBER', false, false), (?, ?, 'MEMBER', true, true)
                """, table, actor, table, target, table, frozen);
        Cookie actorSession = loginAs("hostactor");
        Cookie targetSession = loginAs("hosttarget");
        Cookie outsideSession = loginAs("hostoutsider");
        Jwt validated = decoder.decode(actorSession.getValue());
        Csrf csrf = csrf();
        mvc.perform(put("/tables/" + table + "/host/" + target).cookie(csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "anonymous")).andExpect(status().isUnauthorized());
        mvc.perform(put("/tables/" + table + "/host/" + target).cookie(actorSession)
                        .header("Origin", "http://127.0.0.1:8080").header("Idempotency-Key", "no-csrf"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/tables/" + table + "/host/" + target).cookie(actorSession, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token()))
                .andExpect(status().isBadRequest());
        mvc.perform(hostRequest(table, actor, targetSession, csrf, "member")).andExpect(status().isForbidden());
        mvc.perform(hostRequest(table, target, outsideSession, csrf, "outsider")).andExpect(status().isNotFound());
        mvc.perform(hostRequest(table, outsider, actorSession, csrf, "not-member")).andExpect(status().isNotFound());
        mvc.perform(hostRequest(table, UUID.randomUUID(), actorSession, csrf, "missing"))
                .andExpect(status().isNotFound());
        mvc.perform(hostRequest(table, actor, actorSession, csrf, "self")).andExpect(status().isConflict());
        MvcResult inactive = mvc.perform(hostRequest(table, frozen, actorSession, csrf, "frozen"))
                .andExpect(status().isConflict()).andReturn();
        assertThat(json.readTree(inactive.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("host_target_inactive");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM http_idempotency WHERE user_id = ?", Integer.class, actor))
                .as("refusals keep no claim").isZero();

        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", recipient, actor);
        jdbc.update("INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                invite, table, actor, recipient);
        MvcResult handed = mvc.perform(hostRequest(table, target, actorSession, csrf, "hand"))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(handed.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(jdbc.queryForObject("""
                SELECT role = 'HOST' AND can_bet AND can_text AND can_react AND can_send_gifs
                FROM table_members WHERE table_id = ? AND user_id = ?
                """, Boolean.class, table, target)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT role = 'MEMBER' AND can_bet AND can_text AND can_react AND can_send_gifs
                FROM table_members WHERE table_id = ? AND user_id = ?
                """, Boolean.class, table, actor)).as("the old host keeps every permission").isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM table_invites WHERE id = ?", String.class, invite))
                .isEqualTo("CANCELLED");
        // A retry replays though they're no longer the host.
        mvc.perform(hostRequest(table, target, actorSession, csrf, "hand")).andExpect(status().isNoContent());
        mvc.perform(hostRequest(table, target, actorSession, csrf, "hand-again")).andExpect(status().isForbidden());
        mvc.perform(hostRequest(table, actor, targetSession, csrf, "hand-back")).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND role = 'HOST'",
                Integer.class, table)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE table_members SET role = 'HOST' WHERE table_id = ? AND user_id = ?",
                table, target)).as("one host per table").isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ?", Integer.class, table))
                .isEqualTo(2);
        assertThat(eventCount("table.host.changed.v1", table) + eventCount("chat.message.created.v1", table))
                .isEqualTo(4);
        jdbc.update("UPDATE users SET username = 'hostrenamed' WHERE id = ?", target);
        JsonNode renamed = json.readTree(mvc.perform(get("/chat/" + table + "/messages").cookie(actorSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(renamed.path("items").get(0).path("text").asText()).isEqualTo("hostrenamed is now the host");
        assertThat(renamed.path("items").get(1).path("text").asText()).isEqualTo("hostactor is now the host");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM chat_messages WHERE table_id = ? AND system_subject_id = ? AND text LIKE '%hosttarget%'
                """, Integer.class, table, target)).isZero();
        jdbc.update("""
                UPDATE users SET status = 'DELETED', deleted_at = now(), username = NULL, hue = NULL WHERE id = ?
                """, target);
        JsonNode deleted = json.readTree(mvc.perform(get("/chat/" + table + "/messages").cookie(actorSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(deleted.path("items").get(0).path("text").asText()).isEqualTo("Deleted user is now the host");
        assertThat(deleted.toString()).doesNotContain("hosttarget", "hostrenamed");
        mvc.perform(hostRequest(table, target, actorSession, csrf, "deleted-target")).andExpect(status().isNotFound());
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO chat_messages (id, table_id, kind, text, system_subject_id)
                VALUES (?, ?, 'system', 'Invalid', ?)
                """, UUID.randomUUID(), table, actor)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO chat_messages (id, table_id, kind, text, system_event, system_subject_id)
                VALUES (?, ?, 'system', 'hosttarget is now the host', 'host_changed', ?)
                """, UUID.randomUUID(), table, actor)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", table);
        mvc.perform(hostRequest(table, frozen, actorSession, csrf, "archived")).andExpect(status().isNotFound());
        jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE user_id = ?", actor);
        assertThatThrownBy(() -> tableHosts.handOver(validated, table, frozen, "expired"))
                .isInstanceOf(MutationAuthentication.ExpiredSession.class);
    }

    @Test
    void concurrentHandoversLeaveExactlyOneHost() throws Exception {
        UUID host = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'hostracehost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostracea', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostraceb', 1, 'PLAYER', 'ACTIVE')
                """, host, first, second);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Race', 'T', 1000000)", table);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER'), (?, ?, 'MEMBER')
                """, table, host, table, first, table, second);
        Jwt hostJwt = decoder.decode(loginAs("hostracehost").getValue());
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        try {
            java.util.function.Function<UUID, java.util.concurrent.Future<String>> handTo = target -> executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                try {
                    return tableHosts.handOver(hostJwt, table, target, "hand-" + target).name();
                } catch (Refusal refused) {
                    return String.valueOf(refused.status());
                }
            });
            var one = handTo.apply(first);
            var two = handTo.apply(second);
            start.countDown();
            assertThat(List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("DONE", "403");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND role = 'HOST'",
                    Integer.class, table)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ?",
                    Integer.class, table)).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void handoverAndInvitationAcceptanceSerialize() throws Exception {
        UUID sender = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID invite = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'hostinvitea', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostinviteb', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostinvitec', 1, 'PLAYER', 'ACTIVE')
                """, sender, other, recipient);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Race', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, sender, table, other);
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", recipient, sender);
        jdbc.update("INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                invite, table, sender, recipient);
        Jwt senderJwt = decoder.decode(loginAs("hostinvitea").getValue());
        Jwt recipientJwt = decoder.decode(loginAs("hostinvitec").getValue());
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        try {
            var handOver = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                return tableHosts.handOver(senderJwt, table, other, "hand-race");
            });
            var accept = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                try {
                    return invitationResponses.respond(recipientJwt, invite, true, "accept-race");
                } catch (InvitationResponseService.Stale stale) {
                    return null; // the handover won: the invitation was cancelled
                } catch (Refusal refused) {
                    assertThat(refused.status()).isEqualTo(404);
                    return null;
                }
            });
            start.countDown();
            assertThat(handOver.get(10, TimeUnit.SECONDS)).isEqualTo(WriteOutcome.DONE);
            WriteOutcome outcome = accept.get(10, TimeUnit.SECONDS);
            assertThat(outcome).isIn(WriteOutcome.DONE, null);
            boolean accepted = outcome == WriteOutcome.DONE;
            assertThat(jdbc.queryForObject("SELECT status FROM table_invites WHERE id = ?", String.class, invite))
                    .isEqualTo(accepted ? "ACCEPTED" : "CANCELLED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND user_id = ?",
                    Integer.class, table, recipient)).isEqualTo(accepted ? 1 : 0);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void handoverObservesACoordinatedConcurrentFreezeOfTheTarget() throws Exception {
        UUID actor = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'hostfreezea', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostfreezeb', 1, 'PLAYER', 'ACTIVE')
                """, actor, other);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Freeze', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, actor, table, other);
        Jwt actorJwt = decoder.decode(loginAs("hostfreezea").getValue());
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try {
            var freeze = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, other);
                jdbc.queryForObject("SELECT id FROM tables WHERE id = ? FOR UPDATE", UUID.class, table);
                jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", other);
                locked.countDown();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var handOver = executor.submit(() -> tableHosts.handOver(actorJwt, table, other, "freeze-race"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                            AND query LIKE '%FROM users WHERE id IN%')
                        """, Boolean.class));
                if (!waiting) Thread.sleep(25);
            }
            assertThat(waiting).isTrue();
            release.countDown();
            freeze.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> handOver.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(TableHostService.InactiveTarget.class);
            assertThat(jdbc.queryForObject("SELECT role FROM table_members WHERE table_id = ? AND user_id = ?",
                    String.class, table, actor)).isEqualTo("HOST");
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void handoverExpiryRollsBackRolesInviteMessageAndClaim() throws Exception {
        UUID actor = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID invite = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'hostexpirea', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostexpireb', 1, 'PLAYER', 'ACTIVE'),
                (?, 'hostexpirec', 1, 'PLAYER', 'ACTIVE')
                """, actor, target, recipient);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Expiry', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, actor, table, target);
        jdbc.update("INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                invite, table, actor, recipient);
        Jwt validated = decoder.decode(loginAs("hostexpirea").getValue());
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var blocker = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.execute("LOCK TABLE chat_messages IN EXCLUSIVE MODE");
                locked.countDown();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            java.time.Instant expiry = java.time.Instant.now().plusSeconds(3);
            Jwt expiring = Jwt.withTokenValue("expiring").header("alg", "HS256")
                    .subject(actor.toString()).claim("jti", validated.getId())
                    .issuedAt(java.time.Instant.now().minusSeconds(1)).expiresAt(expiry).build();
            var update = executor.submit(() -> tableHosts.handOver(expiring, table, target, "expiry"));
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2500);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                waiting = waitingOnLock();
                if (!waiting) Thread.sleep(25);
            }
            assertThat(waiting).isTrue();
            Thread.sleep(Math.max(0, java.time.Duration.between(java.time.Instant.now(), expiry).toMillis()) + 100);
            release.countDown();
            blocker.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> update.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(MutationAuthentication.ExpiredSession.class);
            assertThat(jdbc.queryForObject("SELECT role FROM table_members WHERE table_id = ? AND user_id = ?",
                    String.class, table, actor)).isEqualTo("HOST");
            assertThat(jdbc.queryForObject("SELECT role FROM table_members WHERE table_id = ? AND user_id = ?",
                    String.class, table, target)).isEqualTo("MEMBER");
            assertThat(jdbc.queryForObject("SELECT status FROM table_invites WHERE id = ?", String.class, invite))
                    .isEqualTo("PENDING");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM http_idempotency WHERE user_id = ?",
                    Integer.class, actor)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ?",
                    Integer.class, table)).isZero();
            assertThat(eventCount(null, table)).isZero();
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void tableCreationAndMemberRequestsRespectPreferencesAndReplay() throws Exception {
        UUID host = UUID.randomUUID();
        UUID friend = UUID.randomUUID();
        UUID follower = UUID.randomUUID();
        UUID closed = UUID.randomUUID();
        UUID frozen = UUID.randomUUID();
        UUID blocked = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        UUID decliner = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'createhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'createfriend', 1, 'PLAYER', 'ACTIVE'),
                (?, 'createfollower', 1, 'PLAYER', 'ACTIVE'),
                (?, 'createclosed', 1, 'PLAYER', 'ACTIVE'),
                (?, 'createfrozen', 1, 'PLAYER', 'FROZEN'),
                (?, 'createblocked', 1, 'PLAYER', 'ACTIVE'),
                (?, 'createstranger', 1, 'PLAYER', 'ACTIVE'),
                (?, 'createdecliner', 1, 'PLAYER', 'ACTIVE')
                """, host, friend, follower, closed, frozen, blocked, stranger, decliner);
        jdbc.update("""
                INSERT INTO follows (follower_id, followee_id) VALUES
                (?, ?), (?, ?), (?, ?), (?, ?), (?, ?), (?, ?), (?, ?)
                """, friend, host, host, friend, follower, host, closed, host, frozen, host, blocked, host,
                decliner, host);
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", blocked, host);
        // A follower who could be asked hears not_accepting for a Closed setting and for a frozen account alike (here
        // an open one), so a freeze reads as a setting. Closed behind a block or from a non-follower stays not_added.
        jdbc.update("""
                INSERT INTO invite_preferences (user_id, following, friends) VALUES
                (?, 'closed', 'open'), (?, 'closed', 'closed'), (?, 'open', 'open'), (?, 'closed', 'closed')
                """, closed, blocked, frozen, stranger);
        Cookie session = loginAs("createhost");
        Csrf csrf = csrf();
        var input = json.createObjectNode().put("name", "  Weekend  ").put("emoji", "🏈")
                .put("startingPointsCents", 10_000);
        var ids = input.putArray("memberIds");
        for (UUID id : List.of(friend, follower, closed, frozen, blocked, missing, host, stranger)) {
            ids.add(id.toString());
        }
        String body = json.writeValueAsString(input);
        MvcResult created = mvc.perform(tablePost("/tables", session, csrf, "create-table", body))
                .andExpect(status().isCreated()).andReturn();
        JsonNode response = json.readTree(created.getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("TableCreationResult").validate(response)).isEmpty();
        UUID table = UUID.fromString(response.path("table").path("id").asText());
        assertThat(response.path("table").path("name").asText()).isEqualTo("Weekend");
        assertThat(response.path("table").path("startingPointsCents").asInt()).isEqualTo(10_000);
        assertThat(response.path("outcomes").findValuesAsText("outcome"))
                .containsExactly("added", "invited", "not_accepting", "not_accepting", "not_added", "not_added",
                        "not_added", "not_added");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_invites WHERE table_id = ? AND user_id IN (?, ?)",
                Integer.class, table, closed, frozen)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ?",
                Integer.class, table)).isEqualTo(2);
        UUID invite = jdbc.queryForObject("SELECT id FROM table_invites WHERE table_id = ? AND user_id = ?",
                UUID.class, table, follower);
        assertThat(invite).isNotNull();
        // The host's read marks who has a request from them; a member's read doesn't carry it.
        JsonNode hostView = json.readTree(mvc.perform(get("/tables/" + table).cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hostView.path("invitedIds")).extracting(JsonNode::asText).containsExactly(follower.toString());
        assertThat(OpenApiSchemas.load("Table").validate(hostView)).isEmpty();
        JsonNode friendView = json.readTree(mvc.perform(get("/tables/" + table).cookie(loginAs("createfriend")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(friendView.has("invitedIds")).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ? AND text ILIKE '%invit%'",
                Integer.class, table)).isZero();
        assertThat(events("table.invitation.created.v1", follower).stream()
                .filter(event -> event.path("aggregateType").asText().equals("user"))).hasSize(1);
        mvc.perform(invitationResponse(invite, loginAs("createfollower"), csrf, "accept-created-invite", true))
                .andExpect(status().isNoContent());
        // Accepted: no longer a request. A decline still reads as one (the host isn't told), until its 30 days end.
        jdbc.update("""
                INSERT INTO table_invites (id, table_id, from_id, user_id, status, created_at) VALUES
                (?, ?, ?, ?, 'DECLINED', now()), (?, ?, ?, ?, 'DECLINED', now() - interval '31 days')
                """, UUID.randomUUID(), table, host, decliner, UUID.randomUUID(), table, host, stranger);
        JsonNode afterAccept = json.readTree(mvc.perform(get("/tables/" + table).cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(afterAccept.path("invitedIds")).extracting(JsonNode::asText).containsExactly(decliner.toString());
        jdbc.update("UPDATE tables SET name = 'Renamed' WHERE id = ?", table);
        MvcResult replay = mvc.perform(tablePost("/tables", session, csrf, "create-table", body))
                .andExpect(status().isCreated()).andReturn();
        JsonNode replayed = json.readTree(replay.getResponse().getContentAsString());
        assertThat(replayed.path("table").path("name").asText()).isEqualTo("Renamed");
        assertThat(replayed.path("table").path("memberIds").size()).isEqualTo(3);
        assertThat(replayed.path("outcomes")).isEqualTo(response.path("outcomes"));
        mvc.perform(tablePost("/tables", session, csrf, "create-table", body.replace("Weekend", "Other")))
                .andExpect(status().isConflict());
        mvc.perform(tablePost("/tables", session, csrf, "bad", "{\"name\":\"X\",\"emoji\":\"🏈\",\"startingPointsCents\":10000,\"memberIds\":[\""
                + friend + "\",\"" + friend + "\"]}")).andExpect(status().isBadRequest());
        mvc.perform(tablePost("/tables", session, csrf, "bad", "{\"name\":\"X\",\"emoji\":\"no\",\"startingPointsCents\":10000}"))
                .andExpect(status().isBadRequest());
        // Starting points are required, in whole points from 1 to 100,000; the message says so.
        for (String start : List.of("", ",\"startingPointsCents\":null", ",\"startingPointsCents\":0",
                ",\"startingPointsCents\":150", ",\"startingPointsCents\":10000100")) {
            mvc.perform(tablePost("/tables", session, csrf, "bad-start", "{\"name\":\"X\",\"emoji\":\"🏈\"" + start + "}"))
                    .andExpect(status().isBadRequest());
        }
        MvcResult refusedStart = mvc.perform(tablePost("/tables", session, csrf, "bad-start-2",
                "{\"name\":\"X\",\"emoji\":\"🏈\",\"startingPointsCents\":50}")).andExpect(status().isBadRequest()).andReturn();
        assertThat(refusedStart.getResponse().getContentAsString())
                .contains("Starting points are a whole number from 1 to 100,000.");
        var oversized = json.createObjectNode().put("name", "X").put("emoji", "🏈").put("startingPointsCents", 100);
        var tooMany = oversized.putArray("memberIds");
        for (int i = 0; i < 101; i++) tooMany.add(UUID.randomUUID().toString());
        mvc.perform(tablePost("/tables", session, csrf, "bad", json.writeValueAsString(oversized)))
                .andExpect(status().isBadRequest());
        tooMany.remove(100);
        MvcResult boundary = mvc.perform(tablePost("/tables", session, csrf, "limit", json.writeValueAsString(oversized)))
                .andExpect(status().isCreated()).andReturn();
        assertThat(json.readTree(boundary.getResponse().getContentAsString()).path("outcomes").size()).isEqualTo(100);

        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, friend);
        var add = json.createObjectNode();
        add.putArray("userIds").add(friend.toString()).add(closed.toString()).add(decliner.toString());
        String addBody = json.writeValueAsString(add);
        String path = "/tables/" + table + "/members";
        MvcResult firstAdd = mvc.perform(tablePost(path, session, csrf, "add-members", addBody))
                .andExpect(status().isOk()).andReturn();
        JsonNode addResponse = json.readTree(firstAdd.getResponse().getContentAsString());
        for (JsonNode member : addResponse) {
            assertThat(OpenApiSchemas.load("MemberRequestOutcome").validate(member)).isEmpty();
        }
        // A decline from this host within its 30 days isn't asked again, and the answer doesn't give the decline away.
        assertThat(addResponse.findValuesAsText("outcome"))
                .containsExactly("added", "not_accepting", "not_added");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM table_invites WHERE table_id = ? AND user_id = ? AND status = 'PENDING'",
                Integer.class, table, decliner)).isZero();
        assertThat(events("table.invitation.created.v1", decliner)).isEmpty();
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, friend);
        MvcResult addReplay = mvc.perform(tablePost(path, session, csrf, "add-members", addBody))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(addReplay.getResponse().getContentAsString()))
                .isEqualTo(json.readTree(firstAdd.getResponse().getContentAsString()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ? AND user_id = ?",
                Integer.class, table, friend)).isZero();
        // A block cancels a decline like a waiting request, so the host's Requested mark goes with it.
        Cookie declinerSession = loginAs("createdecliner");
        Csrf declinerCsrf = csrf();
        mvc.perform(post("/blocks/" + host).cookie(declinerSession, declinerCsrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", declinerCsrf.token())
                        .header("Idempotency-Key", "decliner-block"))
                .andExpect(status().is2xxSuccessful());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM table_invites WHERE table_id = ? AND user_id = ? AND status = 'DECLINED'",
                Integer.class, table, decliner)).isZero();
        JsonNode afterBlock = json.readTree(mvc.perform(get("/tables/" + table).cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(afterBlock.has("invitedIds") && afterBlock.path("invitedIds").size() > 0).isFalse();
        mvc.perform(tablePost(path, session, csrf, "add-members", "{\"userIds\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(tablePost(path, loginAs("createfollower"), csrf, "not-host", addBody))
                .andExpect(status().isForbidden());
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, host);
        jdbc.update("UPDATE table_members SET role = 'HOST' WHERE table_id = ? AND user_id = ?", table, follower);
        mvc.perform(tablePost(path, session, csrf, "add-members", addBody)).andExpect(status().isNotFound());
        mvc.perform(tablePost("/tables", session, csrf, "create-table", body)).andExpect(status().isNotFound());
    }

    @Test
    void addedMembersAreNamedTwoAtATimeThenCountedAtReadTime() throws Exception {
        UUID host = UUID.randomUUID();
        List<UUID> friends = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, 'addnhost', 1, 'PLAYER', 'ACTIVE')",
                host);
        for (int i = 0; i < friends.size(); i++) {
            jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')",
                    friends.get(i), "addnf" + i);
            jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?), (?, ?)",
                    host, friends.get(i), friends.get(i), host);
        }
        Cookie session = loginAs("addnhost");
        Csrf csrf = csrf();
        var input = json.createObjectNode().put("name", "Named").put("emoji", "🏈").put("startingPointsCents", 10_000);
        var ids = input.putArray("memberIds");
        friends.forEach(id -> ids.add(id.toString()));
        UUID table = UUID.fromString(json.readTree(mvc.perform(tablePost("/tables", session, csrf, "create-named",
                        json.writeValueAsString(input))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).path("table").path("id").asText());
        // One and two people read in full; a second subject that was deleted reads as Deleted user.
        jdbc.update("""
                INSERT INTO chat_messages (id, table_id, kind, text, system_event, system_subject_id,
                                           system_second_subject_id)
                VALUES (?, ?, 'system', 'A member was added', 'members_added', ?, NULL),
                       (?, ?, 'system', '2 members were added', 'members_added', ?, ?),
                       (?, ?, 'system', '3 members were added', 'members_added', ?, ?)
                """, UUID.randomUUID(), table, friends.get(0), UUID.randomUUID(), table, friends.get(1), friends.get(2),
                UUID.randomUUID(), table, friends.get(3), friends.get(0));
        jdbc.update("UPDATE users SET status = 'DELETED', username = NULL, hue = NULL, deleted_at = now() WHERE id = ?",
                friends.get(0));
        JsonNode chat = json.readTree(mvc.perform(get("/chat/" + table + "/messages").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(chat.path("items").findValuesAsText("text")).containsExactly("Table created",
                "Deleted user, addnf1 and 2 others were added", "Deleted user was added", "addnf1 and addnf2 were added",
                "addnf3, Deleted user and 1 other were added");
        // The stored shape is checked: a second subject needs a count of two or more.
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO chat_messages (id, table_id, kind, text, system_event, system_subject_id,
                                           system_second_subject_id)
                VALUES (?, ?, 'system', 'A member was added', 'members_added', ?, ?)
                """, UUID.randomUUID(), table, friends.get(1), friends.get(2)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO chat_messages (id, table_id, kind, text, system_event, system_subject_id,
                                           system_second_subject_id)
                VALUES (?, ?, 'system', '1 members were added', 'members_added', ?, ?)
                """, UUID.randomUUID(), table, friends.get(1), friends.get(2)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void concurrentTableCreationRetriesCreateOnlyOneTable() throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'createretry', 1, 'PLAYER', 'ACTIVE')
                """, user);
        Jwt jwt = decoder.decode(loginAs("createretry").getValue());
        var start = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                return tableCreation.create(jwt, "same-create", "Retry", "🏈", 10_000, List.of());
            });
            var second = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                return tableCreation.create(jwt, "same-create", "Retry", "🏈", 10_000, List.of());
            });
            start.countDown();
            var one = first.get(10, TimeUnit.SECONDS);
            var two = second.get(10, TimeUnit.SECONDS);
            assertThat(one.outcome()).isEqualTo(WriteOutcome.DONE);
            assertThat(two.outcome()).isEqualTo(WriteOutcome.DONE);
            assertThat(one.tableId()).isEqualTo(two.tableId());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE user_id = ?",
                    Integer.class, user)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ?",
                    Integer.class, one.tableId())).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void concurrentTableInvitationAndBlockCannotLeavePendingInvitation() throws Exception {
        UUID host = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'create_racehost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'create_racepeer', 1, 'PLAYER', 'ACTIVE')
                """, host, recipient);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Race', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, host);
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", recipient, host);
        Jwt hostJwt = decoder.decode(loginAs("create_racehost").getValue());
        Jwt recipientJwt = decoder.decode(loginAs("create_racepeer").getValue());
        var start = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var add = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                return tableCreation.add(hostJwt, table, "race-add", List.of(recipient));
            });
            var block = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                return socialMutations.mutate(recipientJwt, host, "race-block", SocialMutationService.Operation.BLOCK);
            });
            start.countDown();
            assertThat(add.get(10, TimeUnit.SECONDS).outcome()).isEqualTo(WriteOutcome.DONE);
            assertThat(block.get(10, TimeUnit.SECONDS)).isEqualTo(WriteOutcome.DONE);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM table_invites WHERE table_id = ? AND user_id = ? AND status = 'PENDING'
                    """, Integer.class, table, recipient)).isZero();
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void tableMemberRequestRollsBackWhenSessionExpiresWhileWaiting() throws Exception {
        UUID host = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'create_expire', 1, 'PLAYER', 'ACTIVE'),
                (?, 'create_expeer', 1, 'PLAYER', 'ACTIVE')
                """, host, recipient);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Wait', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, host);
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", recipient, host);
        Jwt validated = decoder.decode(loginAs("create_expire").getValue());
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var blocker = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM tables WHERE id = ? FOR UPDATE", UUID.class, table);
                locked.countDown();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            java.time.Instant expiry = java.time.Instant.now().plusSeconds(3);
            Jwt expiring = Jwt.withTokenValue("expiring").header("alg", "HS256")
                    .subject(host.toString()).claim("jti", validated.getId())
                    .issuedAt(java.time.Instant.now().minusSeconds(1)).expiresAt(expiry).build();
            var add = executor.submit(() -> tableCreation.add(expiring, table, "expired-add", List.of(recipient)));
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2500);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                            AND query LIKE 'SELECT id FROM tables WHERE id = %FOR UPDATE%')
                        """, Boolean.class));
                if (!waiting) Thread.sleep(25);
            }
            assertThat(waiting).isTrue();
            Thread.sleep(Math.max(0, java.time.Duration.between(java.time.Instant.now(), expiry).toMillis()) + 100);
            release.countDown();
            blocker.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> add.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(MutationAuthentication.ExpiredSession.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM table_invites WHERE table_id = ?",
                    Integer.class, table)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM http_idempotency WHERE user_id = ?",
                    Integer.class, host)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ?",
                    Integer.class, table)).isZero();
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder tablePost(
            String path, Cookie session, Csrf csrf, String key, String body) {
        return post(path).cookie(session, csrf.cookie())
                .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder hostRequest(
            UUID table, UUID target, Cookie session, Csrf csrf, String key) {
        return put("/tables/" + table + "/host/" + target).cookie(session, csrf.cookie())
                .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                .header("Idempotency-Key", key);
    }
}

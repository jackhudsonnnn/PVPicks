package com.p2picks.app.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import com.p2picks.app.common.MembershipLimits;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

/** Friend and table links (domain rules, "Share links"): one person each, 7 days, and only while the maker may share. */
class ShareLinksIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private InvitationExpiry expiry;

    @Autowired
    private SocialAccountCleanup cleanup;

    private UUID maker;
    private UUID guest;
    private UUID other;
    private Cookie makerSession;
    private Cookie guestSession;
    private Cookie otherSession;

    @BeforeEach
    void people() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        maker = user("sm" + tag);
        guest = user("sg" + tag);
        other = user("so" + tag);
        makerSession = loginAs("sm" + tag);
        guestSession = loginAs("sg" + tag);
        otherSession = loginAs("so" + tag);
    }

    private UUID user(String username) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')", id,
                username);
        return id;
    }

    private UUID table() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Linked', 'T', 1000)", id);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", id, maker);
        return id;
    }

    private MvcResult write(String path, Cookie session) throws Exception {
        Csrf csrf = csrf();
        return mvc.perform(post(path).cookie(session, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token())).andReturn();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private String friendLink() throws Exception {
        MvcResult made = write("/me/friend-links", makerSession);
        assertThat(made.getResponse().getStatus()).isEqualTo(201);
        assertThat(OpenApiSchemas.load("ShareLinkToken").validate(body(made))).isEmpty();
        return body(made).path("token").asText();
    }

    private String tableLink(UUID table) throws Exception {
        MvcResult made = write("/tables/" + table + "/invite-links", makerSession);
        assertThat(made.getResponse().getStatus()).isEqualTo(201);
        return body(made).path("token").asText();
    }

    private MvcResult open(String token, Cookie session) throws Exception {
        return mvc.perform(get("/share-links/" + token).cookie(session)).andReturn();
    }

    private int accept(String token, Cookie session) throws Exception {
        return write("/share-links/" + token + "/accept", session).getResponse().getStatus();
    }

    private void assertGone(String token, Cookie session) throws Exception {
        MvcResult opened = open(token, session);
        assertThat(opened.getResponse().getStatus()).isEqualTo(404);
        assertThat(body(opened).path("message").asText()).isEqualTo(ShareLinks.GONE);
        assertThat(accept(token, session)).isEqualTo(404);
    }

    private boolean follows(UUID follower, UUID followee) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM follows WHERE follower_id = ? AND followee_id = ?)", Boolean.class,
                follower, followee));
    }

    private boolean member(UUID table, UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM table_members WHERE table_id = ? AND user_id = ?)", Boolean.class, table,
                user));
    }

    @Test
    void aFriendLinkMakesTwoPeopleFriendsAndWorksForOnlyOne() throws Exception {
        String token = friendLink();
        // Only a hash of the token is stored.
        assertThat(jdbc.queryForList("SELECT row_to_json(l)::text FROM share_links l WHERE from_id = ?", String.class,
                maker).toString()).doesNotContain(token);

        MvcResult opened = open(token, guestSession);
        assertThat(opened.getResponse().getStatus()).isEqualTo(200);
        assertThat(OpenApiSchemas.load("ShareLink").validate(body(opened))).isEmpty();
        assertThat(body(opened).path("fromId").asText()).isEqualTo(maker.toString());
        assertThat(body(opened).path("table").isNull()).isTrue();
        assertThat(body(opened).path("done").asBoolean()).isFalse();
        // Opening it changes nothing.
        assertThat(follows(guest, maker)).isFalse();

        assertThat(accept(token, guestSession)).isEqualTo(204);
        assertThat(follows(guest, maker)).isTrue();
        assertThat(follows(maker, guest)).isTrue();
        // A retry answers the same; anyone else is refused.
        assertThat(accept(token, guestSession)).isEqualTo(204);
        assertThat(body(open(token, guestSession)).path("done").asBoolean()).isTrue();
        assertGone(token, otherSession);
        // Used once: it can't bring the friendship back after an unfollow.
        jdbc.update("DELETE FROM follows WHERE follower_id = ?", maker);
        assertGone(token, guestSession);
    }

    @Test
    void someoneAlreadyFriendsDoesntUseTheLinkUp() throws Exception {
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?), (?, ?)", maker, guest, guest, maker);
        String token = friendLink();
        assertThat(body(open(token, guestSession)).path("done").asBoolean()).isTrue();
        assertThat(accept(token, guestSession)).isEqualTo(204);
        assertThat(accept(token, otherSession)).isEqualTo(204);
        assertThat(follows(other, maker)).isTrue();
    }

    @Test
    void aTableLinkLetsOnePersonInWhateverTheirInviteSettings() throws Exception {
        UUID table = table();
        String token = tableLink(table);
        jdbc.update("INSERT INTO invite_preferences (user_id, friends, following, followers) "
                + "VALUES (?, 'closed', 'closed', 'closed')", guest);
        // A request waiting for the same table is answered by joining.
        UUID invite = UUID.randomUUID();
        jdbc.update("INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                invite, table, maker, guest);

        JsonNode opened = body(open(token, guestSession));
        assertThat(OpenApiSchemas.load("ShareLink").validate(opened)).isEmpty();
        assertThat(opened.path("table").path("name").asText()).isEqualTo("Linked");
        assertThat(opened.path("table").path("memberCount").asInt()).isEqualTo(1);
        assertThat(member(table, guest)).isFalse();

        assertThat(accept(token, guestSession)).isEqualTo(204);
        assertThat(member(table, guest)).isTrue();
        assertThat(follows(guest, maker)).as("a table link makes nobody friends").isFalse();
        assertThat(eventCount("table.member.joined.v1", table)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM table_invites WHERE id = ?", String.class, invite))
                .isEqualTo("CANCELLED");
        assertThat(accept(token, guestSession)).isEqualTo(204);
        assertThat(eventCount("table.member.joined.v1", table)).isEqualTo(1);
        assertGone(token, otherSession);
        // Someone removed can't come back with the link they used.
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, guest);
        assertGone(token, guestSession);
    }

    @Test
    void onlyTheHostSharesATable() throws Exception {
        UUID table = table();
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, guest);
        MvcResult refused = write("/tables/" + table + "/invite-links", guestSession);
        assertThat(refused.getResponse().getStatus()).isEqualTo(403);
        assertThat(body(refused).path("message").asText()).isEqualTo(ShareLinks.HOST_ONLY);
        assertThat(write("/tables/" + table + "/invite-links", otherSession).getResponse().getStatus()).isEqualTo(404);

        // A link stops working once its maker isn't the host, or the table is deleted.
        String token = tableLink(table);
        jdbc.update("UPDATE table_members SET role = 'MEMBER' WHERE table_id = ? AND user_id = ?", table, maker);
        assertGone(token, otherSession);
        jdbc.update("UPDATE table_members SET role = 'HOST' WHERE table_id = ? AND user_id = ?", table, maker);
        assertThat(open(token, otherSession).getResponse().getStatus()).isEqualTo(200);
        jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", table);
        assertGone(token, otherSession);
        assertThat(write("/tables/" + table + "/invite-links", makerSession).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void blocksFreezesExpiryAndYourOwnLinkAreRefused() throws Exception {
        String token = friendLink();
        MvcResult own = open(token, makerSession);
        assertThat(own.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(own).path("code").asText()).isEqualTo("own_link");
        assertThat(accept(token, makerSession)).isEqualTo(409);

        for (List<UUID> pair : List.of(List.of(maker, guest), List.of(guest, maker))) {
            jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", pair.get(0), pair.get(1));
            assertGone(token, guestSession);
            jdbc.update("DELETE FROM blocks WHERE blocker_id = ?", pair.get(0));
        }
        jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", maker);
        assertGone(token, guestSession);
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", maker);
        assertThat(open(token, guestSession).getResponse().getStatus()).isEqualTo(200);

        jdbc.update("UPDATE share_links SET created_at = now() - interval '7 days' WHERE from_id = ?", maker);
        assertGone(token, guestSession);
        expiry.expire();
        assertThat(linksOf(maker)).isZero();

        assertGone(UUID.randomUUID().toString(), guestSession);
        assertThat(open("not-a-token", guestSession).getResponse().getStatus()).isEqualTo(400);
        assertThat(mvc.perform(get("/share-links/" + token)).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void aFullTableLeavesTheLinkWorking() throws Exception {
        UUID table = table();
        String token = tableLink(table);
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                SELECT gen_random_uuid(), left(?, 9) || 'f' || n, 1, 'PLAYER', 'ACTIVE' FROM generate_series(1, ?) n
                """, "f" + table.toString().replace("-", ""), MembershipLimits.MEMBERS_PER_TABLE - 1);
        String crowd = "f" + table.toString().replace("-", "").substring(0, 8) + "f%";
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) "
                + "SELECT ?, id, 'MEMBER' FROM users WHERE username::text LIKE ?", table, crowd);
        MvcResult full = write("/share-links/" + token + "/accept", guestSession);
        assertThat(full.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(full).path("code").asText()).isEqualTo("table_full");
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND role = 'MEMBER'", table);
        assertThat(accept(token, guestSession)).isEqualTo(204);
        assertThat(member(table, guest)).isTrue();
    }

    @Test
    void twoPeopleAtOnceStillMeansOne() throws Exception {
        UUID table = table();
        String token = tableLink(table);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Callable<Integer>> both = List.of(() -> accept(token, guestSession), () -> accept(token, otherSession));
            List<Integer> answers = pool.invokeAll(both).stream().map(answer -> {
                try {
                    return answer.get();
                } catch (Exception failed) {
                    throw new IllegalStateException(failed);
                }
            }).toList();
            assertThat(answers).containsExactlyInAnyOrder(204, 404);
        }
        assertThat(MembershipLimits.members(jdbc, table)).isEqualTo(2);
    }

    @Test
    void aDeletedAccountsLinksGoWithIt() throws Exception {
        String made = friendLink();
        assertThat(accept(made, guestSession)).isEqualTo(204);
        friendLink();
        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.deleted(guest));
        assertThat(linksOf(maker)).as("the one the deleted account used is gone").isEqualTo(1);
        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.deleted(maker));
        assertThat(linksOf(maker)).isZero();
    }

    private int linksOf(UUID user) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM share_links WHERE from_id = ?", Integer.class, user);
        return count == null ? 0 : count;
    }
}

package com.p2picks.app.demo;

import com.p2picks.app.demo.BotWorld.Member;
import com.p2picks.app.demo.BotWorld.Table;
import com.p2picks.app.demo.BotWorld.World;
import com.p2picks.app.demo.DemoRoster.DemoUser;
import com.p2picks.app.points.PointsHostService;
import com.p2picks.app.points.TablePoints;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Bot hosts running their tables' points (domain rules, "Starting points"): topping up players who ran low, settling
 * the table now and then, and ticking Settled on standings recorded with them, each by the host's `settleStyle`.
 */
final class SettlingBots extends BotPlanner {
    private final PointsHostService host;
    private final TablePoints points;

    SettlingBots(BotKit kit, PointsHostService host, TablePoints points) {
        super(kit);
        this.host = host;
        this.points = points;
    }

    /**
     * Top-ups: a bot host gives back what a player is down once it's more than three quarters of the starting points,
     * a few minutes later. A strict host only does so half the time; never themselves (the rule refuses it).
     */
    void planTopUps(World world, Instant now) {
        long hour = now.getEpochSecond() / 3600;
        for (Table table : world.tables().values()) {
            List<Member> hosts = world.botsIn(table.id(), bots).stream().filter(Member::host).toList();
            if (hosts.isEmpty()) continue;
            DemoUser bot = bots.get(hosts.getFirst().user());
            for (Map.Entry<UUID, TablePoints.Points> member : points.byMember(table.id()).entrySet()) {
                if (member.getKey().equals(bot.id())) continue;
                TablePoints.Points held = member.getValue();
                // Down by more than three quarters of the start (what a top-up gives back, never what's in play).
                BigInteger mostOfIt = BigInteger.valueOf(held.startCents() - held.startCents() / 4);
                if (held.topUpCents().compareTo(mostOfIt) <= 0) continue;
                Random fixed = new Random(member.getKey().hashCode() * 31L + hour);
                if (bot.profile().settleStyle() == DemoProfile.SettleStyle.STRICT && fixed.nextBoolean()) continue;
                if (!decide("top-up-" + hour, table.id(), member.getKey())) continue;
                plan(now.plus(Duration.ofSeconds(30 + fixed.nextInt(240))), "top-up",
                        () -> act(bot.id(), jwt -> host.topUp(jwt, table.id(), member.getKey(), key()).outcome().name()));
            }
        }
    }

    /** Settle table: a bot host settles once enough results have come in since the last time, about hourly. */
    void planSettleTable(World world, Instant now) {
        long hour = now.getEpochSecond() / 3600;
        for (Table table : world.tables().values()) {
            List<Member> hosts = world.botsIn(table.id(), bots).stream().filter(Member::host).toList();
            if (hosts.isEmpty()) continue;
            int results = jdbc.queryForObject("""
                    SELECT count(*) FROM bets b
                    WHERE b.table_id = ? AND b.status = 'SETTLED' AND NOT b.is_4fun
                      AND b.closed_at > COALESCE((SELECT max(s.created_at) FROM table_sessions s
                                                  WHERE s.table_id = b.table_id), '-infinity')
                    """, Integer.class, table.id());
            if (results < 6 || !decide("settle-table-" + hour, table.id(), null)) continue;
            UUID bot = hosts.getFirst().user();
            plan(now.plus(Duration.ofSeconds(random().nextInt(120))), "settle-table",
                    () -> act(bot, jwt -> host.settleTable(jwt, table.id(), key()).outcome().name()));
        }
    }

    /**
     * Settled ticks: a bot ticks the standings recorded with it as the host, after a wait by its style (prompt:
     * minutes; slow and strict: hours; lenient: minutes, and it also ticks players who are up on it).
     */
    void planSettledTicks(World world, Instant now) {
        if (world.botIds().isEmpty()) return;
        jdbc.query("""
                SELECT s.id, s.host_id, s.net_cents, s.created_at FROM standings s
                JOIN tables t ON t.id = s.table_id AND t.archived_at IS NULL
                JOIN table_members m ON m.table_id = s.table_id AND m.user_id = s.host_id
                WHERE s.host_id = ANY (?::uuid[]) AND s.settled_at IS NULL AND s.net_cents <> 0
                  AND s.user_id <> s.host_id
                ORDER BY s.created_at, s.id LIMIT 50
                """, rs -> {
                    UUID standing = rs.getObject("id", UUID.class);
                    DemoUser bot = bots.get(rs.getObject("host_id", UUID.class));
                    if (bot == null) return;
                    Random fixed = new Random(standing.hashCode());
                    var style = bot.profile().settleStyle();
                    Duration wait = switch (style) {
                        case PROMPT, LENIENT -> Duration.ofMinutes(2 + fixed.nextInt(20));
                        case SLOW, STRICT -> Duration.ofMinutes(60 + fixed.nextInt(300));
                    };
                    // A player who's up on the host is waiting on the host; only a lenient host ticks those itself.
                    if (rs.getLong("net_cents") > 0 && style != DemoProfile.SettleStyle.LENIENT && fixed.nextBoolean()) {
                        return;
                    }
                    if (now.isBefore(rs.getTimestamp("created_at").toInstant().plus(wait))
                            || !decide("settled", standing, bot.id())) {
                        return;
                    }
                    plan(now, "standing-settled",
                            () -> act(bot.id(), jwt -> host.setSettled(jwt, standing, true, key()).name()));
                }, array(world.botIds()));
    }
}

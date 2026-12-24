package com.p2picks.app.demo;

import com.p2picks.app.common.Refusal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.bets.BetLockService;
import com.p2picks.app.bets.BetPickService;
import com.p2picks.app.bets.SportsProposalService;
import com.p2picks.app.bets.SportsResolutionService;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.bets.U2PickDefinition;
import com.p2picks.app.bets.U2PickProposalService;
import com.p2picks.app.bets.U2PickResolutionService;
import com.p2picks.app.demo.DemoRoster.DemoUser;
import com.p2picks.app.feedback.FeedbackService;
import com.p2picks.app.moderation.ReportService;
import com.p2picks.app.security.PasswordlessSignIn;
import com.p2picks.app.points.PointsHostService;
import com.p2picks.app.points.TablePoints;
import com.p2picks.app.sports.FeedGame;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.GameSync;
import com.p2picks.app.sports.League;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The main accounts' past, played out through the real services and then backdated: the pro's ~300 tickets over
 * 90 days with top-ups, Settle table every couple of weeks and Settled ticks, the intermediate's handful, the pro's
 * 20 Pending bets, and open reports for the admin. Going through the services keeps bets, picks, ledger, top-ups
 * and standings consistent by construction; only timestamps are rewritten afterwards. See docs/site/demo-data.md.
 */
@Component
@ConditionalOnProperty(name = "pvpicks.demo.enabled", havingValue = "true")
public class DemoHistory {
    private static final Logger log = LoggerFactory.getLogger(DemoHistory.class);
    static final int PRO_DAYS = 90;
    static final int PRO_PENDING = 20;
    static final int INTERMEDIATE_TICKETS = 8;
    private static final int SETTLE_EVERY_DAYS = 14;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final Clock clock;
    private final PasswordlessSignIn signIn;
    private final GameSync games;
    private final U2PickProposalService u2picks;
    private final SportsProposalService sportsBets;
    private final BetPickService picks;
    private final BetLockService locks;
    private final U2PickResolutionService u2pickResults;
    private final SportsResolutionService sportsResults;
    private final PointsHostService pointsHost;
    private final TablePoints points;
    private final ReportService reports;
    private final FeedbackService feedback;
    private final Map<UUID, DemoUser> bots = DemoRoster.users().stream()
            .collect(Collectors.toMap(DemoUser::id, Function.identity()));

    DemoHistory(JdbcTemplate jdbc, PlatformTransactionManager transactions, ObjectMapper json, Clock clock,
            PasswordlessSignIn signIn, GameSync games, U2PickProposalService u2picks,
            SportsProposalService sportsBets, BetPickService picks, BetLockService locks,
            U2PickResolutionService u2pickResults, SportsResolutionService sportsResults,
            PointsHostService pointsHost, TablePoints points, ReportService reports, FeedbackService feedback) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.json = json;
        this.clock = clock;
        this.signIn = signIn;
        this.games = games;
        this.u2picks = u2picks;
        this.sportsBets = sportsBets;
        this.picks = picks;
        this.locks = locks;
        this.u2pickResults = u2pickResults;
        this.sportsResults = sportsResults;
        this.pointsHost = pointsHost;
        this.points = points;
        this.reports = reports;
        this.feedback = feedback;
    }

    /** What was seeded, for the log and tests. */
    public record Summary(int proTickets, int intermediateTickets, int proPending, int sessions, int reports) {}

    /** Seeds the history into a freshly seeded world. Each step is its own transaction, as live requests are. */
    public Summary seed() {
        Run run = new Run(clock.instant());
        run.history(DemoWorld.PRO, PRO_DAYS, 3.6, Integer.MAX_VALUE);
        run.history(DemoWorld.INTERMEDIATE, 45, 1.0, INTERMEDIATE_TICKETS);
        run.settleUp(DemoWorld.INTERMEDIATE);
        run.backdate();
        int pending = run.pending(DemoWorld.PRO, PRO_PENDING);
        int filed = run.reports();
        run.feedback();
        return new Summary(run.tickets(DemoWorld.PRO), run.tickets(DemoWorld.INTERMEDIATE), pending,
                run.tableSessions.size(), filed);
    }

    private record TableInfo(UUID id, UUID host, Instant createdAt, List<UUID> members) {}

    private record Played(UUID bet, Instant createdAt, Instant locksAt, Instant closedAt) {}

    /** Past any window after lock (bets.LiveBetWindow: well under a minute on real plans). */
    private static final Duration FETCH_AFTER_LOCK = Duration.ofMinutes(5);

    /**
     * The longest an evening's story runs from its start: an NFL game's final (tip-off half an hour before the evening,
     * 190 minutes long) and the 20-minute wait before score bets settle, or a custom question closing up to three hours
     * after a late lock. With a margin, six hours.
     */
    static final Duration STORY_LENGTH = Duration.ofHours(6);

    /**
     * Whether an evening's story is over by {@code now}, so its bets can be resolved as of now. Just after midnight in
     * New York, yesterday's late games aren't: that evening is left out until morning (it would leave its score bets
     * pending).
     */
    static boolean storyOver(Instant evening, Instant now) {
        return !evening.plus(STORY_LENGTH).isAfter(now);
    }

    /** One seeding run: its random source, sessions, and what to backdate at the end. */
    private final class Run {
        private final Instant now;
        private final Random random = new Random(DemoRoster.SEED + 2);
        private final Map<UUID, Jwt> sessions = new HashMap<>();
        private final List<Played> played = new ArrayList<>();
        private final Map<UUID, Instant> tableSessions = new LinkedHashMap<>();
        private final Map<UUID, Instant> tickTimes = new HashMap<>();
        /** Chat messages written while playing a day, by message order range, and when that day closed. */
        private final List<long[]> messageRanges = new ArrayList<>();
        private final List<Instant> messageCloses = new ArrayList<>();
        private int gameNumber;

        Run(Instant now) {
            this.now = now;
        }

        Jwt as(UUID user) {
            return sessions.computeIfAbsent(user, signIn::session);
        }

        String key() {
            return UUID.randomUUID().toString();
        }

        /** The user's tables, except Mosh Pit: it has no seeded past, so the pro's story stays as documented. */
        List<TableInfo> tables(UUID user) {
            List<TableInfo> tables = new ArrayList<>();
            jdbc.query("""
                    SELECT t.id, t.created_at,
                           (SELECT h.user_id FROM table_members h WHERE h.table_id = t.id AND h.role = 'HOST'
                            ORDER BY h.joined_at LIMIT 1) AS host
                    FROM tables t JOIN table_members m ON m.table_id = t.id
                    WHERE m.user_id = ? AND t.archived_at IS NULL AND t.id <> ? ORDER BY t.created_at
                    """, rs -> {
                        UUID id = rs.getObject("id", UUID.class);
                        tables.add(new TableInfo(id, rs.getObject("host", UUID.class),
                                rs.getTimestamp("created_at").toInstant(), jdbc.queryForList(
                                        "SELECT user_id FROM table_members WHERE table_id = ? AND can_bet",
                                        UUID.class, id)));
                    }, user, DemoWorld.CROWD_TABLE);
            return tables;
        }

        Instant evening(int daysAgo) {
            LocalDate day = LocalDate.ofInstant(now, BotMind.NEW_YORK).minusDays(daysAgo);
            return day.atTime(LocalTime.of(18, 0)).atZone(BotMind.NEW_YORK).toInstant()
                    .plus(Duration.ofMinutes(random.nextInt(300)));
        }

        long lastMessage() {
            Long order = jdbc.queryForObject("SELECT max(message_order) FROM chat_messages", Long.class);
            return order == null ? 0 : order;
        }

        /** {@code perDay} tickets a day for {@code days} days (at most {@code limit}), each in one of the user's tables. */
        void history(UUID user, int days, double perDay, int limit) {
            List<TableInfo> tables = tables(user);
            int made = 0;
            for (int daysAgo = days; daysAgo >= 1 && made < limit; daysAgo--) {
                Instant evening = evening(daysAgo);
                if (!storyOver(evening, now)) continue;
                List<TableInfo> open = tables.stream().filter(t -> t.createdAt().isBefore(evening)).toList();
                int count = perDay >= 1 ? (int) Math.floor(perDay) + (random.nextDouble() < perDay % 1 ? 1 : 0)
                        : random.nextDouble() < perDay ? 1 : 0;
                if (limit < Integer.MAX_VALUE) count = random.nextInt(days) < limit ? 1 : 0;
                if (open.isEmpty() || count == 0) continue;
                long firstMessage = lastMessage();
                Game game = random.nextDouble() < 0.6 ? game(evening) : null;
                List<Played> sportsBets = new ArrayList<>();
                List<UUID[]> u2pickBets = new ArrayList<>();
                Instant closed = evening;
                for (int i = 0; i < count && made < limit; i++) {
                    TableInfo table = DemoLines.any(random, open);
                    Instant createdAt = evening.plus(Duration.ofMinutes(i * 25L + random.nextInt(20)));
                    Duration window = Duration.ofSeconds(120 + random.nextInt(481));
                    boolean sports = game != null && random.nextDouble() < 0.5;
                    UUID bet = play(user, table, sports ? game : null);
                    if (bet == null) continue;
                    made++;
                    Instant locksAt = createdAt.plus(window);
                    Instant closesAt = sports ? game.finalAt().plus(Duration.ofMinutes(20))
                            : locksAt.plus(Duration.ofMinutes(30 + random.nextInt(150)));
                    Played ticket = new Played(bet, createdAt, locksAt, closesAt);
                    played.add(ticket);
                    if (closesAt.isAfter(closed)) closed = closesAt;
                    if (sports) sportsBets.add(ticket);
                    else u2pickBets.add(new UUID[] {bet, table.host()});
                }
                if (game != null) {
                    // A sports bet counts from the first feed fetch after its start, a moment after lock
                    // (bets.LiveBetWindow): note one a few minutes after each lock, in the story's own time, and
                    // lock each bet then too (backdate() keeps that time).
                    sportsBets.sort(java.util.Comparator.comparing(Played::locksAt));
                    for (Played ticket : sportsBets) {
                        Instant fetch = ticket.locksAt().plus(FETCH_AFTER_LOCK);
                        if (fetch.isBefore(game.finalAt())) {
                            games.recordDev(game.league(), List.of(feed(game, false)), fetch);
                        }
                    }
                    finish(game);
                    for (Played ticket : sportsBets) {
                        Instant fetch = ticket.locksAt().plus(FETCH_AFTER_LOCK);
                        if (!fetch.isBefore(game.finalAt())) {
                            games.recordDev(game.league(), List.of(feed(game, true)), fetch);
                        }
                    }
                }
                for (Played ticket : sportsBets) {
                    UUID bet = ticket.bet();
                    // Locked in the story (one-sided bets already washed at lock); then resolved as of now: its game
                    // is long over.
                    jdbc.update("UPDATE bets SET locked_at = ? WHERE id = ? AND locked_at IS NOT NULL",
                            Timestamp.from(ticket.locksAt()), bet);
                    sportsResults.resolve(bet, now);
                }
                for (UUID[] bet : u2pickBets) resolveU2Pick(bet[0], bet[1]);
                if (user.equals(DemoWorld.PRO)) {
                    for (int t = 0; t < open.size(); t++) {
                        topUpLow(open.get(t));
                        if ((daysAgo + t * 3) % SETTLE_EVERY_DAYS == 0) settle(open.get(t), closed.plusSeconds(600), daysAgo);
                    }
                }
                messageRanges.add(new long[] {firstMessage, lastMessage()});
                messageCloses.add(closed);
            }
        }

        /** A ticket for {@code user}: someone at the table proposes, the user and some table-mates pick, it locks. */
        UUID play(UUID user, TableInfo table, Game game) {
            // Only the user and demo users: one main account's story doesn't spill into another's.
            List<UUID> members = table.members().stream()
                    .filter(member -> member.equals(user) || bots.containsKey(member)).toList();
            UUID proposer = random.nextDouble() < 0.25 || members.size() < 2 ? user : DemoLines.any(random, members);
            long wager = 25L * (2 + random.nextInt(19));
            UUID bet;
            List<String> choices;
            String mode;
            BigDecimal line = null;
            try {
                if (game != null) {
                    boolean total = random.nextBoolean();
                    mode = total ? "totals" : "spreads";
                    line = total ? BigDecimal.valueOf(game.total() + random.nextInt(21) - 10).add(new BigDecimal("0.5"))
                            : BigDecimal.valueOf(1 + random.nextInt(8)).add(new BigDecimal("0.5"))
                                    .multiply(BigDecimal.valueOf(random.nextBoolean() ? 1 : -1));
                    var proposal = new SportsProposalService.Proposal(mode, game.id(), line, false, wager, 300);
                    bet = sportsBets.create(as(proposer), table.id(), proposal, key()).betId();
                } else {
                    mode = "u2pick";
                    DemoLines.Question question = DemoLines.any(random, DemoLines.QUESTIONS);
                    var proposal = new U2PickProposalService.Proposal(
                            new U2PickDefinition(question.question(), question.choices()), json.createObjectNode(),
                            wager, 300, null);
                    bet = u2picks.create(as(proposer), table.id(), proposal, key()).betId();
                }
            } catch (RuntimeException refused) {
                log.debug("Demo history proposal refused: {}", refused.toString());
                return null;
            }
            if (bet == null) return null;
            try {
                choices = json.readValue(jdbc.queryForObject("SELECT choices::text FROM bets WHERE id = ?",
                        String.class, bet), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
            } catch (com.fasterxml.jackson.core.JsonProcessingException unreadable) {
                throw new IllegalStateException(unreadable);
            }
            List<UUID> pickers = new ArrayList<>(List.of(user));
            for (UUID member : members) {
                if (member.equals(user)) continue;
                DemoUser bot = bots.get(member);
                double chance = bot == null ? 0.4 : bot.profile().joinBetChance();
                if (random.nextDouble() < chance) pickers.add(member);
            }
            for (UUID picker : pickers) {
                DemoUser bot = bots.get(picker);
                String choice = BotMind.pick(random, bot == null ? DemoProfile.PickStyle.RANDOM
                        : bot.profile().pickStyle(), mode, line, choices);
                try {
                    picks.change(as(picker), bet, choice, key());
                } catch (RuntimeException refused) {
                    log.debug("Demo history pick refused: {}", refused.toString());
                }
            }
            locks.lockNow(bet);
            return bet;
        }

        void resolveU2Pick(UUID bet, UUID host) {
            // One-sided or empty bets already washed at lock (domain rules, "Wash triggers").
            if (!"PENDING".equals(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet))) {
                return;
            }
            List<String> picked = jdbc.queryForList("SELECT choice FROM picks WHERE bet_id = ?", String.class, bet);
            if (picked.isEmpty()) return;
            u2pickResults.resolve(as(host), bet, DemoLines.any(random, picked), key());
        }

        /** The host tops up anyone down by more than three quarters of the start, as a host would by evening's end. */
        void topUpLow(TableInfo table) {
            points.byMember(table.id()).forEach((member, held) -> {
                if (member.equals(table.host()) || held.topUpCents().compareTo(
                        java.math.BigInteger.valueOf(held.startCents() - held.startCents() / 4)) <= 0) {
                    return;
                }
                try {
                    pointsHost.topUp(as(table.host()), table.id(), member, key());
                } catch (RuntimeException refused) {
                    log.debug("Demo history top-up skipped: {}", refused.toString());
                }
            });
        }

        /** The host settles the table; older sessions are mostly ticked Settled, the latest stay open. */
        void settle(TableInfo table, Instant at, int daysAgo) {
            try {
                UUID session = pointsHost.settleTable(as(table.host()), table.id(), key()).sessionId();
                tableSessions.put(session, at);
                if (daysAgo > 7) tick(session, at, false);
            } catch (RuntimeException refused) {
                log.debug("Demo history settle skipped: {}", refused.toString());
            }
        }

        /** The intermediate's own table settles once, and every standing he's in is ticked: a tidy, short history. */
        void settleUp(UUID user) {
            for (TableInfo table : tables(user)) {
                if (table.host().equals(user)) settle(table, now.minus(Duration.ofDays(2)), 30);
            }
            List<UUID> open = jdbc.queryForList("""
                    SELECT DISTINCT session_id FROM standings
                    WHERE (user_id = ? OR host_id = ?) AND session_id IS NOT NULL AND settled_at IS NULL
                      AND net_cents <> 0 AND user_id <> host_id
                    """, UUID.class, user, user);
            for (UUID session : open) tick(session, tableSessions.getOrDefault(session, now.minus(Duration.ofDays(2))), true);
        }

        private record Standing(UUID id, UUID player, UUID host) {}

        /** The session's host ticks its standings Settled (most of them, or all), hours to days after it. */
        void tick(UUID session, Instant at, boolean all) {
            List<Standing> standings = jdbc.query("""
                    SELECT id, user_id, host_id FROM standings
                    WHERE session_id = ? AND settled_at IS NULL AND net_cents <> 0 AND user_id <> host_id
                    """, (rs, row) -> new Standing(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                            rs.getObject("host_id", UUID.class)), session);
            for (Standing standing : standings) {
                boolean intermediate = standing.player().equals(DemoWorld.INTERMEDIATE)
                        || standing.host().equals(DemoWorld.INTERMEDIATE);
                if (!all && !intermediate && random.nextDouble() >= 0.9) continue;
                try {
                    pointsHost.setSettled(as(standing.host()), standing.id(), true, key());
                    Instant ticked = at.plus(Duration.ofHours(2 + random.nextInt(70)));
                    Instant latest = now.minus(Duration.ofMinutes(5));
                    tickTimes.put(standing.id(), ticked.isAfter(latest) ? latest : ticked);
                } catch (RuntimeException refused) {
                    log.debug("Demo history Settled tick refused: {}", refused.toString());
                }
            }
        }

        private record Game(String id, League league, String providerId, Instant tipOff, Instant finalAt,
                int home, int away, String homeTeam, String awayTeam) {
            int total() {
                return home + away;
            }
        }

        /** A past game, live while that evening's bets are made; it goes final once they're locked. */
        Game game(Instant evening) {
            boolean nba = random.nextDouble() < 0.7;
            League league = nba ? League.NBA : League.NFL;
            String providerId = "DEV-history-" + (++gameNumber);
            int home = nba ? 95 + random.nextInt(40) : 10 + random.nextInt(25);
            int away = nba ? 95 + random.nextInt(40) : 10 + random.nextInt(25);
            if (home == away) home++;
            String[] teams = nba ? new String[] {"BOS", "LAL", "DEN", "MIL", "GSW", "NYK"}
                    : new String[] {"KC", "BUF", "PHI", "SF", "DET", "BAL"};
            int h = random.nextInt(teams.length);
            int a = (h + 1 + random.nextInt(teams.length - 1)) % teams.length;
            Instant tipOff = evening.minus(Duration.ofMinutes(30));
            Game game = new Game(league + "-" + providerId, league, providerId, tipOff,
                    tipOff.plus(Duration.ofMinutes(nba ? 140 : 190)), home, away, teams[h], teams[a]);
            games.recordDev(league, List.of(feed(game, false)), tipOff.plus(Duration.ofMinutes(20)));
            return game;
        }

        void finish(Game game) {
            games.recordDev(game.league(), List.of(feed(game, true)), game.finalAt());
        }

        FeedGame feed(Game game, boolean finished) {
            return new FeedGame(game.league(), game.providerId(), finished ? GameStatus.FINAL : GameStatus.LIVE,
                    game.tipOff(), finished ? 4 : 1, finished ? null : "8:00",
                    team(game.homeTeam(), finished ? game.home() : 0), team(game.awayTeam(), finished ? game.away() : 0),
                    null);
        }

        FeedGame.Team team(String abbreviation, int score) {
            int quarter = score / 4;
            return new FeedGame.Team(abbreviation, abbreviation, "", score,
                    score == 0 ? List.of(0) : List.of(quarter, quarter, quarter, score - 3 * quarter));
        }

        /** {@code count} Pending bets for the user, locked over the last few hours in his tables. */
        int pending(UUID user, int count) {
            List<TableInfo> tables = tables(user);
            List<String> live = jdbc.queryForList("""
                    SELECT id FROM games WHERE provider_id LIKE 'DEV-demo-%' AND status = 'LIVE'
                    """, String.class);
            int made = 0;
            // Bets where everyone picked the same side wash at lock, so it takes a few more tries to get there.
            for (int i = 0; i < count * 6 && made < count; i++) {
                TableInfo table = DemoLines.any(random, tables);
                Game game = null;
                if (!live.isEmpty() && made % 3 == 0) {
                    String id = DemoLines.any(random, live);
                    Integer total = jdbc.queryForObject(
                            "SELECT coalesce(home_score, 0) + coalesce(away_score, 0) FROM games WHERE id = ?",
                            Integer.class, id);
                    League league = League.valueOf(id.substring(0, 3));
                    // Roughly where the game will end: what's scored so far plus a typical rest of the game.
                    game = new Game(id, league, null, now, now, total + (league == League.NBA ? 110 : 20), 0, "", "");
                }
                UUID bet = play(user, table, game);
                if (bet == null) continue;
                // Washed at lock (one side only): it stays as a recent wash and doesn't count.
                if (!"PENDING".equals(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet))) {
                    continue;
                }
                made++;
                Instant createdAt = now.minus(Duration.ofMinutes(20 + random.nextInt(280)));
                Instant locksAt = createdAt.plus(Duration.ofSeconds(120 + random.nextInt(480)));
                transaction.executeWithoutResult(status -> jdbc.update("""
                        UPDATE bets SET created_at = ?, locks_at = ?, locked_at = ? WHERE id = ?
                        """, Timestamp.from(createdAt), Timestamp.from(locksAt), Timestamp.from(locksAt), bet));
            }
            return made;
        }

        /** A few open reports for the admin: troublemakers reported by people who share a table with them. */
        int reports() {
            String[][] notes = {
                {"harassment", "Keeps trash talking me after every bet."},
                {"spam", "Posts the same GIF over and over."},
                {"settlement", "Keeps saying we're square when we aren't."},
                {"offensive", "Language in the table chat."},
                {"other", "Something feels off about this account."},
                {"harassment", "Won't stop pinging the table."}};
            List<UUID[]> pairs = jdbc.query("""
                    SELECT a.user_id AS reporter, b.user_id AS target, a.table_id FROM table_members a
                    JOIN table_members b ON b.table_id = a.table_id AND b.user_id <> a.user_id
                    WHERE a.user_id <> ALL (?::uuid[]) AND b.user_id <> ALL (?::uuid[])
                    ORDER BY a.table_id, a.user_id, b.user_id
                    """, (rs, row) -> new UUID[] {rs.getObject("reporter", UUID.class),
                            rs.getObject("target", UUID.class), rs.getObject("table_id", UUID.class)},
                    "{" + DemoWorld.ADMIN + "," + DemoWorld.PRO + "," + DemoWorld.INTERMEDIATE + "," + DemoWorld.NEWBIE + "}",
                    "{" + DemoWorld.ADMIN + "," + DemoWorld.NEWBIE + "}");
            List<UUID[]> trolls = pairs.stream().filter(pair -> bots.containsKey(pair[1])
                    && bots.get(pair[1]).archetype() == DemoProfile.Archetype.TROLL).toList();
            List<UUID[]> from = trolls.isEmpty() ? pairs : trolls;
            int filed = 0;
            Set<UUID> reporters = new HashSet<>();
            for (int i = 0; i < from.size() && filed < notes.length; i++) {
                UUID[] pair = from.get(random.nextInt(from.size()));
                if (!reporters.add(pair[0])) continue;
                String[] note = notes[filed];
                try {
                    reports.submit(as(pair[0]), key(),
                            new ReportService.Submission(pair[1], note[0], note[1], pair[2], null, null));
                    filed++;
                } catch (Refusal refused) {
                    // Not a report this pair can file; try another.
                }
            }
            return filed;
        }

        /** A few pieces of feedback for the admin's inbox, from random demo players. */
        void feedback() {
            String[][] items = {
                {"bug", "The ticker froze on the Knicks game until I refreshed the page."},
                {"mode", "A first-to-score bet would be great for NFL Sundays."},
                {"perk", "Let hosts pin one bet to the top of the table."},
                {"gif", "Please add more celebration GIFs, the overtime ones are gone."},
                {"other", "A nudge to tick Settled would save me a lot of nagging."}};
            List<UUID> players = jdbc.queryForList("""
                    SELECT id FROM users WHERE role = 'PLAYER' AND status = 'ACTIVE' AND id <> ALL (?::uuid[])
                    ORDER BY id
                    """, UUID.class, "{" + DemoWorld.PRO + "," + DemoWorld.INTERMEDIATE + "," + DemoWorld.NEWBIE + "}");
            if (players.isEmpty()) return;
            for (String[] item : items) {
                UUID from = players.get(random.nextInt(players.size()));
                feedback.submit(as(from), key(), new FeedbackService.Submission(item[0], item[1], null));
            }
        }

        int tickets(UUID user) {
            return jdbc.queryForObject("""
                    SELECT count(*) FROM picks p JOIN bets b ON b.id = p.bet_id
                    WHERE p.user_id = ? AND b.status IN ('SETTLED', 'WASHED')
                    """, Integer.class, user);
        }

        /**
         * Rewrites timestamps so the story happened when it says it did. Chat positions, sessions, standings and the
         * ledger are normally immutable; their guards are off only inside this transaction (dev demo only).
         */
        void backdate() {
            transaction.executeWithoutResult(status -> {
                jdbc.execute("ALTER TABLE chat_messages DISABLE TRIGGER chat_messages_position_immutable");
                jdbc.execute("ALTER TABLE table_sessions DISABLE TRIGGER table_sessions_append_only");
                jdbc.execute("ALTER TABLE standings DISABLE TRIGGER standings_protected");
                jdbc.execute("ALTER TABLE ledger_entries DISABLE TRIGGER ledger_entries_append_only");
                jdbc.batchUpdate("""
                        UPDATE bets SET created_at = ?, locks_at = ?,
                            locked_at = CASE WHEN locked_at IS NULL THEN NULL ELSE ?::timestamptz END,
                            closed_at = CASE WHEN closed_at IS NULL THEN NULL ELSE ?::timestamptz END
                        WHERE id = ?
                        """, played.stream().map(p -> new Object[] {Timestamp.from(p.createdAt()),
                                Timestamp.from(p.locksAt()), Timestamp.from(p.locksAt()),
                                Timestamp.from(p.closedAt()), p.bet()}).toList());
                jdbc.batchUpdate("""
                        UPDATE picks SET picked_at = ?::timestamptz + (random() * (?::timestamptz - ?::timestamptz))
                        WHERE bet_id = ?
                        """, played.stream().map(p -> new Object[] {Timestamp.from(p.createdAt()),
                                Timestamp.from(p.locksAt()), Timestamp.from(p.createdAt()), p.bet()}).toList());
                // A bet's points were recorded when it closed, so each past settle lists the tickets it covered.
                jdbc.batchUpdate("UPDATE ledger_entries SET created_at = ? WHERE bet_id = ?", played.stream()
                        .map(p -> new Object[] {Timestamp.from(p.closedAt()), p.bet()}).toList());
                // A day's chat happened when the day's bets closed.
                for (int i = 0; i < messageRanges.size(); i++) {
                    long[] range = messageRanges.get(i);
                    jdbc.update("""
                            UPDATE chat_messages m SET created_at = ?::timestamptz
                            WHERE m.message_order > ? AND m.message_order <= ?
                            """, Timestamp.from(messageCloses.get(i)), range[0], range[1]);
                }
                // A session, its standings and its chat card happened when the host settled.
                for (Map.Entry<UUID, Instant> session : tableSessions.entrySet()) {
                    Timestamp at = Timestamp.from(session.getValue());
                    jdbc.update("UPDATE table_sessions SET created_at = ? WHERE id = ?", at, session.getKey());
                    jdbc.update("UPDATE standings SET created_at = ? WHERE session_id = ?", at, session.getKey());
                    jdbc.update("UPDATE chat_messages SET created_at = ? WHERE session_id = ?", at, session.getKey());
                }
                jdbc.batchUpdate("UPDATE standings SET settled_at = ? WHERE id = ? AND settled_at IS NOT NULL",
                        tickTimes.entrySet().stream().map(e -> new Object[] {Timestamp.from(e.getValue()), e.getKey()})
                                .toList());
                jdbc.execute("ALTER TABLE chat_messages ENABLE TRIGGER chat_messages_position_immutable");
                jdbc.execute("ALTER TABLE table_sessions ENABLE TRIGGER table_sessions_append_only");
                jdbc.execute("ALTER TABLE standings ENABLE TRIGGER standings_protected");
                jdbc.execute("ALTER TABLE ledger_entries ENABLE TRIGGER ledger_entries_append_only");
            });
        }
    }
}

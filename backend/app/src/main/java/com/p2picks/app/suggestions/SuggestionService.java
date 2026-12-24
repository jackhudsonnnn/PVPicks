package com.p2picks.app.suggestions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.bets.ProposalDrafts;
import com.p2picks.app.common.BetTypes;
import com.p2picks.app.common.RateLimiter;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.security.MutationAuthentication;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Suggested bets (owner decisions, 2026-12-21; domain rules, "Suggested bets"): a table's feed of ready-to-send bets in the
 * Propose sheet. Each page serves the next {@link #PAGE_SIZE} best candidates the viewer hasn't been served this feed
 * session (a session is one opening of the feed, named by the client), ranked for this table ({@link Features},
 * {@link Learner}, {@link Ranker}), and records them with what ranked them. The client reports how long each ticket
 * was on screen ({@link #seen}), which the next page reads for live skips. Each page stores up to a page of rows, so
 * pages are capped at {@link #PAGES_PER_HOUR} an hour and {@link #PAGES_PER_DAY} a day per account, as well as the
 * per-minute limit (`RateLimits`).
 */
@Service
public class SuggestionService {
    static final int PAGE_SIZE = 10;
    /** On screen for less than this, a ticket counts as a quick skip. */
    static final int SKIP_MS = 1_500;
    /** How many of the table's newest bets set the usual wager and window. */
    static final int USUAL_DEPTH = 30;
    static final int MAX_SEEN_BATCH = 50;
    static final int MAX_SEEN_MS = 600_000;
    /** About ten times a very heavy player's day (50 openings of Propose, a few pages each). */
    static final int PAGES_PER_HOUR = 200;
    static final int PAGES_PER_DAY = 500;
    static final String TOO_MANY_THIS_HOUR =
            "You've loaded a lot of suggested bets this hour. Type a bet, or write your own in U2Pick, for now.";
    static final String TOO_MANY = "You've loaded a lot of suggested bets today. Type a bet, or write your own in U2Pick, for now.";

    static final String NOTHING = "No bets to suggest right now. Type one, or write your own in U2Pick.";
    static final String NOTHING_FILTERED = "Nothing to suggest for these filters. Set one back to Any for more.";
    static final String END = "That's every suggestion for now. Type a bet, or write your own in U2Pick.";

    /** The filters a page is asked with; null means Any. */
    public record Filters(String league, String gameId, String mode) {
        static final Filters ANY = new Filters(null, null, null);
    }

    /** A filter's choice: its id and what the dropdown shows. */
    public record Choice(String id, String label) {}

    /** The filter dropdowns' choices: the leagues, games and modes with suggestions now, each within the ones before. */
    public record Choices(List<Choice> leagues, List<Choice> games, List<Choice> modes) {}

    /**
     * One suggested ticket. {@code config} is a sports bet's terms as its proposal sends them, or a card game's rules
     * as its bet stores them (what the ticket reads); {@code rules} is a card game's rules as its proposal sends them;
     * {@code wagerCents} and {@code windowSec} start at the table's usual ones and may be changed before sending.
     */
    public record Item(UUID suggestionId, int position, String modeId, String league, String gameId, JsonNode config,
                       JsonNode rules, Boolean includesOvertime, String question, List<String> choices,
                       long wagerCents, int windowSec) {}

    /**
     * A page. {@code canSend} is false when the viewer can't propose here (and {@code note} says why); {@code note}
     * is otherwise what to show after the last ticket once {@code more} is false: why there's nothing, or that the
     * feed has run out.
     */
    public record Page(boolean canSend, List<Item> items, boolean more, String note, Choices filters) {}

    /** How long one ticket was on screen. */
    public record Seen(UUID suggestionId, int seenMs) {}

    private final ProposalDrafts drafts;
    private final Candidates candidates;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    private final MutationAuthentication authentication;
    private final RateLimiter limiter;
    private final Learner learner;

    SuggestionService(ProposalDrafts drafts, Candidates candidates, JdbcTemplate jdbc, ObjectMapper json,
            Clock clock, MutationAuthentication authentication, RateLimiter limiter, Learner learner) {
        this.learner = learner;
        this.drafts = drafts;
        this.candidates = candidates;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.authentication = authentication;
        this.limiter = limiter;
    }

    /** Counts a page against the viewer's hourly and daily caps: before {@link #page}, outside its transaction. */
    public void countPage(Jwt jwt) {
        String subject = "user:" + jwt.getSubject();
        // The hour first, so a page refused for the hour doesn't count toward the day.
        RateLimiter.Decision hour = limiter.acquire("suggestions.hour", subject, PAGES_PER_HOUR, Duration.ofHours(1));
        if (!hour.allowed()) throw Refusal.tooMany("rate_limited", TOO_MANY_THIS_HOUR, hour.retryAfterSeconds());
        RateLimiter.Decision day = limiter.acquire("suggestions.day", subject, PAGES_PER_DAY, Duration.ofDays(1));
        if (!day.allowed()) throw Refusal.tooMany("rate_limited", TOO_MANY, day.retryAfterSeconds());
    }

    @Transactional
    public Page page(Jwt jwt, UUID tableId, UUID session, Filters filters) {
        // Holds the account row, so a page can't store rows for an account being deleted or frozen meanwhile.
        authentication.lockActive(jwt);
        UUID viewer = UUID.fromString(jwt.getSubject());
        ProposalDrafts.Standing standing = drafts.standing(tableId, viewer)
                .orElseThrow(() -> Refusal.notFound("Table not found."));
        String block = standing.proposeBlock().orElse(null);
        if (block != null) return new Page(false, List.of(), false, block, new Choices(List.of(), List.of(), List.of()));
        TableHistory history = TableHistory.load(jdbc, json, tableId);
        // A kind the table already has open isn't suggested again until it closes, nor offered as a filter choice.
        Set<String> open = history.bets().stream().filter(TableHistory.Bet::open).map(TableHistory.Bet::key)
                .collect(Collectors.toSet());
        List<Candidate> all = candidates.forTable(tableId, standing.settings()).stream()
                .filter(candidate -> !open.contains(candidate.key())).toList();
        Choices choices = choices(all, filters);
        List<Candidate> matching = all.stream().filter(matches(filters)).toList();

        record Row(String key, String mode, String gameId, Integer seenMs, boolean sent) {}
        List<Row> served = jdbc.query("""
                SELECT s.candidate_key, s.mode, s.game_id, s.seen_ms,
                       EXISTS (SELECT 1 FROM bets b WHERE b.suggestion_id = s.id) AS sent
                FROM suggestions s
                WHERE s.viewer_id = ? AND s.feed_session = ? AND s.table_id = ?
                ORDER BY s."position"
                """, (rs, row) -> new Row(rs.getString("candidate_key"), rs.getString("mode"),
                        rs.getString("game_id"), (Integer) rs.getObject("seen_ms"), rs.getBoolean("sent")),
                viewer, session, tableId);
        Set<String> servedKeys = served.stream().map(Row::key).collect(Collectors.toSet());

        Instant now = clock.instant();
        // The table's model, sampled once for this viewer's feed session, so the order holds while they scroll.
        Learner.Model model = learner.model(tableId);
        double[] mean = model.mean();
        double[] sampled = model.sample(new java.util.Random(java.util.Objects.hash(tableId, viewer, session)));
        Map<Ranker.Scored, double[]> features = new HashMap<>();
        Map<Ranker.Scored, Double> means = new HashMap<>();
        List<Ranker.Scored> pool = new ArrayList<>();
        for (Candidate candidate : matching) {
            if (servedKeys.contains(candidate.key())) continue;
            double[] x = Features.of(candidate, history, now);
            Ranker.Scored scored = new Ranker.Scored(candidate, Learner.score(sampled, x));
            features.put(scored, x);
            means.put(scored, Learner.score(mean, x));
            pool.add(scored);
        }
        List<Ranker.Served> before = new ArrayList<>(served.stream().map(row -> new Ranker.Served(row.mode(),
                row.gameId(), !row.sent() && row.seenMs() != null && row.seenMs() < SKIP_MS)).toList());
        List<Ranker.Scored> page = new ArrayList<>();
        // The feed's first ticket plays it safe: the best mean score, not a sample.
        if (served.isEmpty() && !pool.isEmpty()) {
            Ranker.Scored top = pool.stream().max(Comparator.<Ranker.Scored>comparingDouble(means::get)
                    .thenComparing(scored -> scored.candidate().key(), Comparator.reverseOrder())).orElseThrow();
            page.add(top);
            before.add(new Ranker.Served(top.candidate().mode(), top.candidate().gameId(), false));
        }
        List<Ranker.Scored> rest = pool.stream().filter(scored -> !page.contains(scored)).toList();
        page.addAll(Ranker.order(rest, before, PAGE_SIZE - page.size()));

        List<Item> items = new ArrayList<>();
        int position = served.size();
        for (Ranker.Scored scored : page) {
            Candidate candidate = scored.candidate();
            UUID id = UUID.randomUUID();
            ObjectNode terms = json.createObjectNode();
            terms.set("config", candidate.config());
            if (candidate.rules() != null) terms.set("rules", candidate.rules());
            if (candidate.includesOvertime() != null) terms.put("includesOvertime", candidate.includesOvertime());
            terms.put("question", candidate.question());
            terms.set("choices", json.valueToTree(candidate.choices()));
            boolean stored = !jdbc.queryForList("""
                    INSERT INTO suggestions (id, table_id, viewer_id, feed_session, candidate_key, mode, game_id, terms,
                                             features, score, mean_score, "position")
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::double precision[], ?, ?, ?)
                    ON CONFLICT (viewer_id, feed_session, candidate_key) DO NOTHING
                    RETURNING id
                    """, UUID.class, id, tableId, viewer, session, candidate.key(), candidate.mode(),
                    candidate.gameId(), terms.toString(), Learner.array(features.get(scored)), scored.score(), means.get(scored),
                    position + 1)
                    .isEmpty();
            if (!stored) continue;
            position++;
            boolean card = Candidates.CARD_GAMES.contains(candidate.mode());
            items.add(new Item(id, position, candidate.mode(), candidate.league(), candidate.gameId(),
                    candidate.config(), candidate.rules(), candidate.includesOvertime(), candidate.question(),
                    candidate.choices(),
                    usualWager(history, card ? candidate.mode() : null), usualWindow(history,
                            card ? candidate.mode() : null)));
        }
        boolean more = pool.size() > page.size();
        String note = more ? null
                : served.isEmpty() && items.isEmpty() ? (Filters.ANY.equals(filters) ? NOTHING : NOTHING_FILTERED)
                : END;
        return new Page(true, items, more, note, choices);
    }

    /** Records how long tickets of the viewer's feed were on screen (the longest report stands). */
    @Transactional
    public void seen(Jwt jwt, UUID tableId, List<Seen> seen) {
        authentication.lockActive(jwt);
        UUID viewer = UUID.fromString(jwt.getSubject());
        if (seen.size() > MAX_SEEN_BATCH) {
            throw new Refusal(400, "bad_request", "Send at most " + MAX_SEEN_BATCH + " tickets at a time.");
        }
        List<Object[]> rows = new ArrayList<>();
        for (Seen one : seen) {
            if (one.suggestionId() == null || one.seenMs() < 0) throw new Refusal(400, "bad_request",
                    "Each ticket needs its suggestion id and a time on screen of 0 or more.");
            int ms = Math.min(one.seenMs(), MAX_SEEN_MS);
            rows.add(new Object[] {ms, one.suggestionId(), tableId, viewer, ms});
        }
        // Only a longer time writes: a repeated or older report changes nothing.
        jdbc.batchUpdate("""
                UPDATE suggestions SET seen_ms = ?, seen_at = coalesce(seen_at, now())
                WHERE id = ? AND table_id = ? AND viewer_id = ? AND (seen_ms IS NULL OR seen_ms < ?)
                """, rows);
        learner.seen(tableId, viewer);
    }

    /** The table's most common wager over its newest bets (a card game's over its own mode's), else the default. */
    static long usualWager(TableHistory history, String cardMode) {
        return usual(kind(history, cardMode).stream().map(TableHistory.Bet::wagerCents).toList(),
                ProposalDrafts.LIMITS.wagerDefault());
    }

    /** The table's most common pick (or join) window over its newest bets, on the offered choices, else the default. */
    static int usualWindow(TableHistory history, String cardMode) {
        List<Integer> choices = ProposalDrafts.LIMITS.windowChoices();
        return usual(kind(history, cardMode).stream().map(bet -> nearest(choices, bet.windowSec())).toList(),
                ProposalDrafts.LIMITS.windowDefault());
    }

    private static List<TableHistory.Bet> kind(TableHistory history, String cardMode) {
        return history.bets().stream()
                .filter(bet -> cardMode == null ? !bet.cardGame() : bet.mode().equals(cardMode))
                .limit(USUAL_DEPTH).toList();
    }

    /** The most frequent value, the newest of those tied; {@code fallback} when there are none. */
    static <T> T usual(List<T> newestFirst, T fallback) {
        Map<T, Integer> counts = new LinkedHashMap<>();
        for (T value : newestFirst) counts.merge(value, 1, Integer::sum);
        return counts.entrySet().stream().max(Comparator.comparingInt(Map.Entry<T, Integer>::getValue)
                // Among ties, the one seen first in the newest-first list wins.
                .thenComparing(entry -> -newestFirst.indexOf(entry.getKey()))).map(Map.Entry::getKey)
                .orElse(fallback);
    }

    private static int nearest(List<Integer> choices, int seconds) {
        return choices.stream().min(Comparator.comparingInt(choice -> Math.abs(choice - seconds))).orElse(seconds);
    }

    private static Predicate<Candidate> matches(Filters filters) {
        return candidate -> (filters.league() == null || filters.league().equals(candidate.league()))
                && (filters.gameId() == null || filters.gameId().equals(candidate.gameId()))
                && (filters.mode() == null || filters.mode().equals(candidate.mode()));
    }

    /** The dropdowns' choices: every league; the games within the chosen league; the modes within both. */
    private static Choices choices(List<Candidate> all, Filters filters) {
        Map<String, Choice> leagues = new LinkedHashMap<>();
        Map<String, Choice> games = new LinkedHashMap<>();
        Map<String, Choice> modes = new LinkedHashMap<>();
        for (Candidate candidate : all) {
            leagues.putIfAbsent(candidate.league(), new Choice(candidate.league(), leagueLabel(candidate.league())));
            boolean inLeague = filters.league() == null || filters.league().equals(candidate.league());
            if (inLeague && candidate.gameId() != null) {
                games.putIfAbsent(candidate.gameId(), new Choice(candidate.gameId(),
                        String.join(" @ ", candidate.facts().teams())));
            }
            boolean inGame = filters.gameId() == null || filters.gameId().equals(candidate.gameId());
            if (inLeague && inGame) {
                modes.putIfAbsent(candidate.mode(), new Choice(candidate.mode(),
                        BetTypes.MODES.getOrDefault(candidate.mode(), candidate.mode())));
            }
        }
        return new Choices(List.copyOf(leagues.values()), List.copyOf(games.values()), List.copyOf(modes.values()));
    }

    private static String leagueLabel(String league) {
        return switch (league) {
            case "CARD_GAMES" -> "Card games";
            default -> league;
        };
    }
}

package com.p2picks.app.suggestions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.betbox.HeadlineStats;
import com.p2picks.app.bets.BetLeague;
import com.p2picks.app.bets.ProposalDrafts;
import com.p2picks.app.bets.SportsDraftService;
import com.p2picks.app.common.BetTypes;
import com.p2picks.app.common.ProposeRules;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.SportsSlate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The bets a table's feed can suggest now: on each of today's games that can still take a bet, one per sports mode its
 * league offers (Spreads and Totals at the suggested line, Player Props for each team's top {@link #PROPS_PER_TEAM}
 * players on their headline stat, King Of The Hill between the two teams' top players, Next Score, Predict Drive), and
 * Jackblack and Hold'em with the table's last rules. Every one is worded and checked by the proposal's own draft
 * ({@link ProposalDrafts}), so it would pass as it stands. A game's candidates are built once every
 * {@link #FRESH_FOR} for every table, then each table keeps the modes and leagues its Bet types allow for members
 * (hosts see the same feed, though they may propose any mode).
 */
@Component
class Candidates {
    static final int PROPS_PER_TEAM = 2;
    static final Duration FRESH_FOR = Duration.ofSeconds(15);
    /** The feed's order of sports modes within a game before ranking (ranking decides the real order). */
    static final List<String> SPORTS_MODES = List.of("spreads", "totals", "player_props", "king_of_the_hill",
            "next_score", "predict_drive");
    static final List<String> CARD_GAMES = List.of(BetTypes.JACKBLACK, BetTypes.HOLDEM);
    /** A member's view of the table's settings: what the hosts turned off applies. */
    private static final ProposeRules.Viewer MEMBER = new ProposeRules.Viewer(false, true);
    private static final int CACHE_LIMIT = 500;

    private record Built(Instant at, List<Candidate> candidates) {}

    private final ProposalDrafts drafts;
    private final SportsDraftService sports;
    private final SportsSlate slate;
    private final GameLookup games;
    private final HeadlineStats headlines;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    private final Map<String, Built> byGame = new ConcurrentHashMap<>();

    Candidates(ProposalDrafts drafts, SportsDraftService sports, SportsSlate slate, GameLookup games,
            HeadlineStats headlines, JdbcTemplate jdbc, ObjectMapper json, Clock clock) {
        this.drafts = drafts;
        this.sports = sports;
        this.slate = slate;
        this.games = games;
        this.headlines = headlines;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** The table's candidates: its leagues' games in the modes it allows, then its card games. */
    List<Candidate> forTable(UUID tableId, ProposeRules.Settings settings) {
        List<Candidate> out = new ArrayList<>();
        for (SportsSlate.Game game : slate.games()) {
            if (ProposeRules.leagueBlock(game.league().name(), settings, MEMBER).isPresent()) continue;
            for (Candidate candidate : game(game)) {
                if (ProposeRules.modeBlock(candidate.mode(), settings, MEMBER).isEmpty()) out.add(candidate);
            }
        }
        for (String mode : CARD_GAMES) {
            if (ProposeRules.modeBlock(mode, settings, MEMBER).isEmpty()) out.add(cardGame(tableId, mode));
        }
        return out;
    }

    /** A game's candidates in every mode its league offers, built at most once per {@link #FRESH_FOR}. */
    private List<Candidate> game(SportsSlate.Game game) {
        Instant now = clock.instant();
        Built built = byGame.get(game.id());
        if (built != null && Duration.between(built.at(), now).compareTo(FRESH_FOR) < 0) return built.candidates();
        if (byGame.size() > CACHE_LIMIT) byGame.clear();
        List<Candidate> fresh = build(game);
        byGame.put(game.id(), new Built(now, fresh));
        return fresh;
    }

    private List<Candidate> build(SportsSlate.Game listed) {
        Optional<GameLookup.Game> found = games.find(listed.id());
        if (found.isEmpty()) return List.of();
        GameLookup.Game game = found.get();
        boolean live = game.status() == GameStatus.LIVE;
        Integer margin = live && game.home().score() != null && game.away().score() != null
                ? Math.abs(game.home().score() - game.away().score()) : null;
        List<String> teams = List.of(listed.away().abbreviation(), listed.home().abbreviation());
        BetLeague league = BetLeague.valueOf(listed.league().name());
        List<SportsSlate.Player> roster = null;
        List<Candidate> out = new ArrayList<>();
        for (String mode : SPORTS_MODES) {
            if (!drafts.leagues(mode).contains(league)) continue;
            switch (mode) {
                case "spreads", "totals", "next_score", "predict_drive" -> draft(listed, mode, null, List.of(),
                        List.of(), new Candidate.Facts(live, listed.startsAt(), margin, teams, List.of(), false))
                        .ifPresent(out::add);
                case "player_props" -> {
                    if (roster == null) roster = slate.roster(listed);
                    for (SportsSlate.Player player : top(roster, teams, PROPS_PER_TEAM)) {
                        String stat = headline(game, listed.league(), player);
                        if (stat == null) continue;
                        draft(listed, mode, stat, List.of(player.id()), List.of(),
                                new Candidate.Facts(live, listed.startsAt(), margin, teams, List.of(player.id()),
                                        false)).ifPresent(out::add);
                    }
                }
                case "king_of_the_hill" -> {
                    if (roster == null) roster = slate.roster(listed);
                    List<SportsSlate.Player> pair = top(roster, teams, 1);
                    if (pair.size() != 2) continue;
                    List<String> stats = pair.stream().map(player -> headline(game, listed.league(), player))
                            .toList();
                    if (stats.contains(null)) continue;
                    List<String> ids = pair.stream().map(SportsSlate.Player::id).toList();
                    draft(listed, mode, null, ids, stats,
                            new Candidate.Facts(live, listed.startsAt(), margin, teams, ids, false))
                            .ifPresent(out::add);
                }
                default -> throw new IllegalStateException("Unknown sports mode " + mode);
            }
        }
        return List.copyOf(out);
    }

    /**
     * The mode's terms on the game with the suggested line or targets, worded by the draft, or empty when the draft
     * finds a problem (no suggestion to start from, the game can't take the mode now). A player's number is suggested
     * only from their sportsbook line: Player Props without one has no line, and King Of The Hill is left out unless
     * both targets come from lines (its floor would read as a projection).
     */
    private Optional<Candidate> draft(SportsSlate.Game game, String mode, String stat, List<String> players,
            List<String> stats, Candidate.Facts facts) {
        SportsDraftService.Draft draft = drafts.sports(new SportsDraftService.Terms(mode, game.id(), null, true, stat,
                players, List.of(), stats));
        if (!draft.problems().isEmpty() || draft.question() == null || draft.choices().isEmpty()) {
            return Optional.empty();
        }
        ObjectNode config = json.createObjectNode();
        boolean marketLine = false;
        if (draft.line() != null) {
            BigDecimal line = draft.line().suggested();
            if (line == null) return Optional.empty();
            config.put("line", line);
            marketLine = SportsDraftService.FROM_LINES.equals(draft.line().source());
        }
        if (!draft.targets().isEmpty()) {
            List<BigDecimal> targets = draft.targets().stream().map(SportsDraftService.NumberRule::suggested)
                    .toList();
            if (targets.stream().anyMatch(Objects::isNull)) return Optional.empty();
            if (!draft.targets().stream().allMatch(rule -> SportsDraftService.FROM_LINES.equals(rule.source()))) {
                return Optional.empty();
            }
            config.set("targets", json.valueToTree(targets));
            marketLine = true;
        }
        if (stat != null) config.put("stat", stat);
        if (!stats.isEmpty()) config.set("stats", json.valueToTree(stats));
        if (!players.isEmpty()) config.set("players", json.valueToTree(players));
        Candidate.Facts withLine = new Candidate.Facts(facts.live(), facts.startsAt(), facts.margin(), facts.teams(),
                facts.players(), marketLine);
        return Optional.of(new Candidate(Candidate.key(mode, game.id(), players, stat), mode,
                game.league().name(), game.id(), config, null, true, draft.question(), draft.choices(), withLine));
    }

    /** Each team's best-ranked players, away team first (the roster is already ranked within each team). */
    private static List<SportsSlate.Player> top(List<SportsSlate.Player> roster, List<String> teams, int each) {
        List<SportsSlate.Player> out = new ArrayList<>();
        for (String team : teams) {
            roster.stream().filter(player -> team.equals(player.team())).limit(each)
                    .forEach(out::add);
        }
        return out;
    }

    /**
     * The player's headline stat ({@code sports/headline-stats.json}): the first with a sportsbook line, else the
     * first listed; null when the league lists none.
     */
    private String headline(GameLookup.Game game, League league, SportsSlate.Player player) {
        List<String> order = headlines.order(league.name(), player.position());
        for (String stat : order) {
            if (sports.propLine(game, player.id(), stat).isPresent()) return stat;
        }
        return order.isEmpty() ? null : order.getFirst();
    }

    /** A card game with the rules this table last played it with, else the starting rules. */
    private Candidate cardGame(UUID tableId, String mode) {
        JsonNode last = jdbc.query("""
                SELECT config::text FROM bets WHERE table_id = ? AND mode = ? ORDER BY created_at DESC LIMIT 1
                """, (rs, row) -> read(rs.getString(1)), tableId, mode).stream().findFirst().orElse(null);
        ProposalDrafts.CardRules rules = drafts.cardRules(mode, last);
        ObjectNode config = json.valueToTree(new LinkedHashMap<>(rules.config()));
        return new Candidate(Candidate.key(mode, null, List.of(), null), mode, BetLeague.CARD_GAMES.name(), null,
                config, json.valueToTree(rules.rules()), null, BetTypes.MODES.get(mode), List.of("Up", "Down"),
                Candidate.Facts.CARD_GAME);
    }

    private JsonNode read(String text) {
        try {
            return json.readTree(text);
        } catch (com.fasterxml.jackson.core.JsonProcessingException unreadable) {
            return null;
        }
    }
}

package com.p2picks.app.betbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.bets.BetLeague;
import com.p2picks.app.bets.ProposalDrafts;
import com.p2picks.app.bets.SportsDraftService;
import com.p2picks.app.common.RateLimiter;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.SportsSlate;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

/**
 * The bet box (PENDING Phase 4): a member types a bet at a table and gets the propose form filled in. Never creates a
 * bet. Reads the table's real games, rosters and betting settings (modes and leagues the hosts turned off are never
 * routed to), checks every result with the proposal's own rules ({@link ProposalDrafts}), and records each message
 * and its result in the bet entry log. Limited to {@link #PER_MINUTE} a minute and {@link #PER_DAY} a day per
 * account, which bounds the model cost.
 */
@Service
public class BetBoxService {
    static final int PER_MINUTE = 6, PER_DAY = 60;
    static final String UNAVAILABLE = "Typing a bet isn't available right now. Pick a mode below instead.";

    /** The answer: the log entry's id (for the next-step report), the landing, and the filled-in terms. */
    public record Reading(UUID entryId, String landing, String message, BetBoxPipeline.Fill fill,
                          BetBoxPipeline.Fill alternative) {}

    private final BetBoxModels models;
    private final BetBoxPipeline pipeline;
    private final ProposalDrafts drafts;
    private final SportsSlate sports;
    private final RateLimiter limiter;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    BetBoxService(BetBoxModels models, Nicknames nicknames, Phrases phrases, HeadlineStats headlines,
            ProposalDrafts drafts, SportsSlate sports, RateLimiter limiter, JdbcTemplate jdbc, ObjectMapper json) {
        this.models = models;
        this.pipeline = new BetBoxPipeline(models, new Names(nicknames), phrases, headlines);
        this.drafts = drafts;
        this.sports = sports;
        this.limiter = limiter;
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Whether typing a bet is offered at all (the models' key is set). */
    public boolean available() {
        return models.configured();
    }

    public Reading read(Jwt jwt, UUID tableId, String message, BetBoxPipeline.Hints hints) {
        UUID user = UUID.fromString(jwt.getSubject());
        ProposalDrafts.Standing standing = drafts.standing(tableId, user)
                .orElseThrow(() -> Refusal.notFound("Table not found."));
        if (!models.configured()) throw new Refusal(503, "bet_box_unavailable", UNAVAILABLE);
        standing.proposeBlock().ifPresent(reason -> {
            throw Refusal.forbidden(reason);
        });
        limit(user, "bet-box.minute", PER_MINUTE, Duration.ofMinutes(1));
        limit(user, "bet-box.day", PER_DAY, Duration.ofDays(1));

        // The sports leagues the hosts left on, then each mode the table offers with the leagues it's in.
        Set<String> sportsLeagues = new LinkedHashSet<>();
        for (League league : League.values()) {
            if (standing.leagueBlock(league.name()).isEmpty()) sportsLeagues.add(league.name());
        }
        Map<String, Set<String>> offered = new LinkedHashMap<>();
        for (String mode : BetBoxCatalog.MODES) {
            if (standing.modeBlock(mode).isPresent()) continue;
            Set<String> in = new LinkedHashSet<>();
            for (BetLeague league : drafts.leagues(mode)) {
                if (!league.sports() || sportsLeagues.contains(league.name())) in.add(league.name());
            }
            if (BetBoxCatalog.SPORTS.contains(mode) && in.isEmpty()) continue;
            offered.put(mode, in);
        }
        BetBoxSlate slate = slate(sportsLeagues);
        BetBoxPipeline.Hints checked = check(hints, offered, slate);
        // A league leaves only its modes.
        Set<String> modes = new LinkedHashSet<>();
        offered.forEach((mode, in) -> {
            if (checked.league() == null || in.contains(checked.league())) modes.add(mode);
        });
        BetBoxPipeline.Context context = new BetBoxPipeline.Context(slate, modes, checked,
                drafts.lastWager(tableId, user).orElse(null), new Rules());
        BetBoxPipeline.Result result;
        try {
            result = pipeline.run(message, context);
        } catch (BetBoxModels.Unavailable unavailable) {
            throw new Refusal(503, "bet_box_unavailable", UNAVAILABLE);
        }
        UUID entry = log(user, tableId, message, checked, result);
        return new Reading(entry, result.landing(), result.message(), result.fill(), result.alternative());
    }

    /** Records what the player did after a reading: sent it as filled in, edited then sent, or backed out. */
    public void nextStep(Jwt jwt, UUID tableId, UUID entryId, String step) {
        if (!Set.of("sent", "edited", "backed_out").contains(step)) {
            throw new Refusal(400, "bad_request", "The next step is sent, edited or backed_out.");
        }
        int updated = jdbc.update("""
                UPDATE bet_box_entries SET next_step = ?, next_step_at = now()
                WHERE id = ? AND table_id = ? AND user_id = ? AND next_step IS NULL
                """, step, entryId, tableId, UUID.fromString(jwt.getSubject()));
        if (updated == 0) {
            Integer mine = jdbc.queryForObject("SELECT count(*) FROM bet_box_entries WHERE id = ? AND table_id = ? "
                    + "AND user_id = ?", Integer.class, entryId, tableId, UUID.fromString(jwt.getSubject()));
            if (mine == null || mine == 0) throw Refusal.notFound("That typed bet isn't there anymore.");
            // Already recorded: the first report stands.
        }
    }

    private void limit(UUID user, String bucket, int limit, Duration window) {
        RateLimiter.Decision decision = limiter.acquire(bucket, "user:" + user, limit, window);
        if (!decision.allowed()) {
            throw Refusal.tooMany("rate_limited", "You've typed a lot of bets. Pick a mode below for now.",
                    decision.retryAfterSeconds());
        }
    }

    /**
     * The dropdowns' hints the table can honor: a mode it offers, a league one of those modes is in, and a game on the
     * slate that a sports mode offered here can be about. A mode outside the league wins over it, as the mode wins over
     * the reading; a game sets its league, and a mode or league it isn't in drops it.
     */
    private static BetBoxPipeline.Hints check(BetBoxPipeline.Hints hints, Map<String, Set<String>> offered,
            BetBoxSlate slate) {
        if (hints == null) return BetBoxPipeline.Hints.NONE;
        String mode = hints.mode() != null && offered.containsKey(hints.mode()) ? hints.mode() : null;
        String league = hints.league() != null
                && offered.values().stream().anyMatch(in -> in.contains(hints.league())) ? hints.league() : null;
        if (mode != null && league != null && !offered.get(mode).contains(league)) league = null;
        BetBoxSlate.Game game = hints.game() == null ? null : slate.game(hints.game());
        if (game != null) {
            String in = game.league();
            boolean sportsHere = mode != null ? BetBoxCatalog.SPORTS.contains(mode) && offered.get(mode).contains(in)
                    : offered.entrySet().stream().anyMatch(e -> BetBoxCatalog.SPORTS.contains(e.getKey())
                            && e.getValue().contains(in));
            if (!sportsHere || (league != null && !league.equals(in))) game = null;
            else league = in;
        }
        return new BetBoxPipeline.Hints(league, mode, game == null ? null : game.id());
    }

    private BetBoxSlate slate(Set<String> leagues) {
        List<BetBoxSlate.Game> games = new ArrayList<>();
        for (SportsSlate.Game game : sports.games()) {
            if (!leagues.contains(game.league().name())) continue;
            List<BetBoxSlate.Player> players = sports.roster(game).stream()
                    .map(player -> new BetBoxSlate.Player(player.id(), player.name(), player.team(),
                            player.position())).toList();
            String date = game.startsAt().atZone(ZoneId.of("America/New_York")).toLocalDate().toString();
            games.add(new BetBoxSlate.Game(game.id(), game.league().name(),
                    game.status() == com.p2picks.app.sports.GameStatus.LIVE, date,
                    new BetBoxSlate.Side(game.away().abbreviation(), game.away().fullName()),
                    new BetBoxSlate.Side(game.home().abbreviation(), game.home().fullName()), players));
        }
        Map<String, Map<String, String>> stats = new LinkedHashMap<>();
        for (League league : League.values()) stats.put(league.name(), SportsSlate.stats(league));
        Map<String, List<BetBoxSlate.Player>> elsewhere = new LinkedHashMap<>();
        for (SportsSlate.Player player : sports.offSlate(sports.games())) {
            String league = player.id().substring(0, player.id().indexOf('-'));
            if (!leagues.contains(league)) continue;
            elsewhere.computeIfAbsent(league, key -> new ArrayList<>())
                    .add(new BetBoxSlate.Player(player.id(), player.name(), player.team(), player.position()));
        }
        return new BetBoxSlate(games, stats, elsewhere);
    }

    private UUID log(UUID user, UUID tableId, String message, BetBoxPipeline.Hints hints,
            BetBoxPipeline.Result result) {
        UUID id = UUID.randomUUID();
        Map<String, Object> hinted = new LinkedHashMap<>();
        if (hints.league() != null) hinted.put("league", hints.league());
        if (hints.mode() != null) hinted.put("mode", hints.mode());
        if (hints.game() != null) hinted.put("game", hints.game());
        Map<String, Object> logged = new LinkedHashMap<>();
        logged.put("message", result.message());
        logged.put("fill", result.fill());
        logged.put("alternative", result.alternative());
        logged.put("trace", result.trace());
        String text = BetBoxText.forLog(message.strip());
        try {
            jdbc.update("""
                    INSERT INTO bet_box_entries (id, user_id, table_id, message, hints, landing, mode, result)
                    VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?::jsonb)
                    """, id, user, tableId, text.length() > BetBoxPipeline.MAX_CHARS
                            ? text.substring(0, BetBoxPipeline.MAX_CHARS) : text,
                    json.writeValueAsString(hinted), result.landing(),
                    result.fill() == null ? null : result.fill().mode(), json.writeValueAsString(logged));
        } catch (com.fasterxml.jackson.core.JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
        return id;
    }

    /** The proposal's own rules, as the pipeline asks them. */
    private final class Rules implements BetBoxPipeline.Rules {
        @Override
        public long wagerDefault() {
            return ProposalDrafts.LIMITS.wagerDefault();
        }

        @Override
        public List<Integer> windowChoices() {
            return ProposalDrafts.LIMITS.windowChoices();
        }

        @Override
        public int windowDefault() {
            return ProposalDrafts.LIMITS.windowDefault();
        }

        @Override
        public Optional<String> wagerProblem(long cents) {
            return drafts.wagerProblem(cents);
        }

        @Override
        public Optional<String> windowProblem(int seconds) {
            return drafts.windowProblem(seconds);
        }

        @Override
        public Optional<String> u2pickProblem(String question, List<String> choices) {
            return drafts.u2pickProblem(question, choices);
        }

        @Override
        public Optional<String> cardRulesProblem(String mode, Map<String, Object> rules) {
            return drafts.cardRulesProblem(mode, json.valueToTree(rules));
        }

        @Override
        public BetBoxPipeline.SportsCheck sports(BetBoxPipeline.Seed seed) {
            return BetBoxService.sports(drafts, seed);
        }
    }

    @SuppressWarnings("unchecked")
    static BetBoxPipeline.SportsCheck sports(ProposalDrafts drafts, BetBoxPipeline.Seed seed) {
        Map<String, Object> config = seed.config() == null ? Map.of() : seed.config();
        Object line = config.get("line");
        List<String> players = (List<String>) config.getOrDefault("players", List.of());
        List<BigDecimal> targets = (List<BigDecimal>) config.getOrDefault("targets", List.of());
        List<String> stats = (List<String>) config.getOrDefault("stats", List.of());
        SportsDraftService.Draft draft = drafts.sports(new SportsDraftService.Terms(seed.modeId(), seed.gameId(),
                line instanceof BigDecimal decimal ? decimal : null,
                seed.includesOvertime() == null || seed.includesOvertime(), (String) config.get("stat"), players,
                targets, stats));
        List<BetBoxPipeline.Problem> problems = draft.problems().stream()
                .map(problem -> new BetBoxPipeline.Problem(problem.field(), problem.message())).toList();
        boolean suggested = (draft.line() != null && draft.line().suggested() != null)
                || (!draft.targets().isEmpty() && draft.targets().stream().allMatch(rule -> rule.suggested() != null));
        boolean fromLines = draft.line() != null && draft.line().suggested() != null
                && SportsDraftService.FROM_LINES.equals(draft.line().source());
        return new BetBoxPipeline.SportsCheck(problems, suggested, fromLines);
    }
}

package com.p2picks.app.sports;

import com.p2picks.app.sports.PlayerStatsLookup.GamePlayer;
import com.p2picks.app.sports.PlayerStatsLookup.ScoreUpdate;
import com.p2picks.app.sports.PlayerStatsLookup.ScoringTotals;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Builds a game's {@link GameTimeline} from the stored snapshots. Each part loads on first use and is kept for the
 * timeline's life (one resolution or one read), so a mode that never asks for player stats never loads them.
 */
@Component
public class GameTimelines {
    private final PlayerStatsLookup stats;
    private final SportsPlans plans;

    GameTimelines(PlayerStatsLookup stats, SportsPlans plans) {
        this.stats = stats;
        this.plans = plans;
    }

    public GameTimeline of(GameLookup.Game game) {
        return new Stored(stats, game, plans.offers(game.league(), FeedDataset.PLAYS));
    }

    private static final class Stored implements GameTimeline {
        private final PlayerStatsLookup stats;
        private final GameLookup.Game game;
        private final boolean playsOffered;
        private List<Play> plays;
        private List<ScoreUpdate> scores;
        private List<ScoringTotals> totals;
        private Map<String, GamePlayer> players;
        private Instant overtimeStart;
        private boolean overtimeLoaded;

        Stored(PlayerStatsLookup stats, GameLookup.Game game, boolean playsOffered) {
            this.stats = stats;
            this.game = game;
            this.playsOffered = playsOffered;
        }

        @Override
        public boolean playsOffered() {
            return playsOffered;
        }

        @Override
        public List<Play> plays() {
            if (plays == null) plays = playsOffered ? stats.plays(game.id()) : List.of();
            return plays;
        }

        @Override
        public List<ScoreUpdate> scores() {
            if (scores == null) scores = stats.scores(game.id());
            return scores;
        }

        @Override
        public List<ScoringTotals> scoringTotals() {
            if (totals == null) {
                totals = stats.scoringTotals(game.id(), game.league(), game.home().abbreviation(),
                        game.away().abbreviation());
            }
            return totals;
        }

        private Map<String, GamePlayer> players() {
            if (players == null) {
                players = new HashMap<>();
                for (GamePlayer player : stats.players(game.id())) players.put(player.id(), player);
            }
            return players;
        }

        @Override
        public boolean played(String playerId) {
            GamePlayer line = players().get(playerId);
            return line != null && line.played();
        }

        @Override
        public int value(String playerId, String stat) {
            GamePlayer line = players().get(playerId);
            return line == null ? 0 : line.stat(stat);
        }

        @Override
        public Instant overtimeStart() {
            if (!overtimeLoaded) {
                overtimeStart = stats.overtimeStart(game.id());
                overtimeLoaded = true;
            }
            return overtimeStart;
        }

        @Override
        public int valueBefore(String playerId, String stat, Instant cutoff) {
            return stats.valueBefore(game.id(), playerId, stat, cutoff);
        }

        @Override
        public Instant firstReached(String playerId, String stat, int target) {
            return stats.firstReached(game.id(), playerId, stat, target);
        }
    }
}

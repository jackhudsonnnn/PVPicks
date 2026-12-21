package com.p2picks.app.bets;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Player Props: one player's stat over or under a line, settled after Final plus the grace period. */
final class PlayerPropsMode extends PlayerMode {
    @Override
    public String id() {
        return "player_props";
    }

    @Override
    public Shape shape() {
        return new Shape(1, true, true, false, false);
    }

    @Override
    String targetLabel() {
        return "Line";
    }

    @Override
    String aroundLock() {
        return LiveBetWindow.LINE_AROUND_LOCK;
    }

    @Override
    public Worded draft(Drafting drafting, SportsDraftService.Terms terms, GameLookup.Game game,
            List<SportsDraftService.Problem> problems) {
        String stat = terms.stat();
        Picked picked = pick(drafting, stat == null ? List.of() : List.of(stat), terms, game, problems);
        if (picked == null) return Worded.incomplete(null, List.of());
        if (picked.players().isEmpty()) {
            // No line until there's a player: it starts above their number.
            problems.add(new SportsDraftService.Problem("players", "Pick a player."));
            return Worded.incomplete(null, List.of());
        }
        PlayerStatsLookup.GamePlayer player = picked.players().getFirst();
        // Above the player's current number. The median sportsbook line while it's fresh, else their season average
        // (as a .5 line), else none.
        SportsDraftService.NumberRule rule = SportsDraftService.PROP.from(BigDecimal.valueOf(player.stat(stat))
                .add(SportsDraftService.HALF));
        Optional<BigDecimal> market = drafting.propLine(game, player.id(), stat);
        Double average = picked.average(player, stat);
        rule = market.isPresent()
                ? rule.suggesting(SportsDraftService.toStep(market.get()), SportsDraftService.FROM_LINES)
                : average != null ? rule.suggesting(BigDecimal.valueOf(Math.floor(average))
                        .add(SportsDraftService.HALF), SportsDraftService.FROM_AVERAGE)
                : rule.waitingAt(rule.min());
        BigDecimal line = terms.line() == null ? rule.suggested() : terms.line();
        if (line == null) {
            problems.add(new SportsDraftService.Problem("line", "Set a line."));
            return Worded.incomplete(rule, List.of());
        }
        if (!rule.allows(line)) {
            problems.add(new SportsDraftService.Problem("line",
                    line.compareTo(rule.min()) < 0 && line.compareTo(SportsDraftService.PROP.min()) >= 0
                            ? "The line must be above the player's current number."
                            : SportsDraftService.lineMessage(rule, line)));
        }
        String label = PlayerStatsLookup.label(game.league(), stat).toLowerCase(Locale.ROOT);
        var config = drafting.object().put("line", line).put("stat", stat);
        config.putArray("players").add(player.id());
        return new Worded(names(picked.players()).getFirst() + " " + label + ": over or under "
                + line.stripTrailingZeros().toPlainString() + "?", List.of("Over", "Under"), rule, List.of(), config);
    }

    @Override
    public Optional<BigDecimal> marketLine(SportsBet bet, GameLookup.Game game, MarketLookup lines) {
        String stat = bet.config().path("stat").asText(null);
        String player = bet.config().path("players").path(0).asText(null);
        if (stat == null || player == null) return Optional.empty();
        return lines.propLine(game, player, stat).map(SportsDraftService::toStep);
    }

    @Override
    public SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline) {
        SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
        if (interrupted != null) return interrupted;
        if (!SportsOutcome.settledFinal(game, now)) return new SportsOutcome.Result.Wait();
        Racer racer = racers(bet).getFirst();
        if (!timeline.played(racer.player())) return new SportsOutcome.Result.Wash(DID_NOT_PLAY);
        int compare = BigDecimal.valueOf(value(timeline, racer, cutoff(bet, timeline))).compareTo(racer.target());
        return compare > 0 ? bet.winner(0) : compare < 0 ? bet.winner(1) : new SportsOutcome.Result.Wash("Push");
    }
}

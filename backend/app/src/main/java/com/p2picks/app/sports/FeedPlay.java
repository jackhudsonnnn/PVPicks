package com.p2picks.app.sports;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * One play from a game's play-by-play, in the canonical feed schema. {@code order} sorts a game's plays in the order
 * they happened (NBA: the provider's play number; NFL: the numeric play id, which grows through the game).
 * {@code providerId} is the provider's key for the play. Scores are the score after the play.
 * {@code scoreValue} is the points the play scored when the provider says (NBA); null otherwise (NFL plays only
 * carry the scores, so the change from the play before tells). {@code participants} are provider player ids.
 */
public record FeedPlay(League league, String gameProviderId, String providerId, long order, Integer period,
                       String clock, String type, String text, boolean scoring, Integer scoreValue,
                       Integer homeScore, Integer awayScore, String teamAbbreviation, List<String> participants,
                       Instant wallclock) {
    public FeedPlay {
        Objects.requireNonNull(league, "league");
        Objects.requireNonNull(gameProviderId, "gameProviderId");
        Objects.requireNonNull(providerId, "providerId");
        participants = List.copyOf(participants);
    }
}

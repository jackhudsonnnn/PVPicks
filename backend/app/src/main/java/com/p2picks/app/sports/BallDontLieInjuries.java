package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * BallDontLie injuries ({@code /nba/v1/player_injuries}, {@code /nfl/v1/player_injuries}), 100 a page. The provider's
 * labels map to four statuses; "available" and labels it doesn't know are skipped, so the player shows no tag.
 */
@Component
class BallDontLieInjuries implements InjuryFeed {
    private final BallDontLieClient client;

    BallDontLieInjuries(BallDontLieClient client) {
        this.client = client;
    }

    @Override
    public InjuryPage injuries(League league, String cursor) throws FeedUnavailable {
        BallDontLieClient.Page page = client.page(league, "injuries",
                league == League.NBA ? "/nba/v1/player_injuries" : "/nfl/v1/player_injuries",
                uri -> uri.queryParam("per_page", 100), cursor);
        return new InjuryPage(parse(league, page.data()), page.nextCursor());
    }

    static List<FeedInjury> parse(League league, Iterable<JsonNode> rows) {
        List<FeedInjury> injuries = new ArrayList<>();
        for (JsonNode row : rows) {
            String player = row.path("player").path("id").asText("");
            FeedInjury.Status status = status(row.path("status").asText(""));
            if (!player.matches("[A-Za-z0-9_-]+") || status == null) continue;
            String note = row.path(league == League.NBA ? "description" : "comment").asText(null);
            injuries.add(new FeedInjury(league, player, status, note == null || note.isBlank() ? null : note.trim(),
                    date(row.path("return_date").asText(null)), BallDontLieGames.instant(row.path("date").asText(null))));
        }
        return injuries;
    }

    /**
     * NBA labels: Out, Doubtful, Questionable, Day-To-Day, Probable, Available. NFL labels: Out, Doubtful,
     * Questionable, and reserve lists (IR, IR-R, PUP-R, NFI-R, Suspended), which all mean out.
     */
    static FeedInjury.Status status(String label) {
        String value = label == null ? "" : label.trim().toLowerCase(Locale.ROOT);
        if (value.equals("out") || value.startsWith("out ") || value.startsWith("ir") || value.startsWith("pup")
                || value.startsWith("nfi") || value.startsWith("susp")) {
            return FeedInjury.Status.OUT;
        }
        return switch (value) {
            case "doubtful" -> FeedInjury.Status.DOUBTFUL;
            case "questionable", "day-to-day" -> FeedInjury.Status.QUESTIONABLE;
            case "probable" -> FeedInjury.Status.PROBABLE;
            default -> null;
        };
    }

    private static LocalDate date(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException exception) {
            return null;
        }
    }
}

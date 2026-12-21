package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.GameTimeline;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Predict Drive's drive reading against every play of the eleven NFL games finished on 2026-12-20, as BallDontLie
 * sent them to production (fixtures/balldontlie/nfl-2026-12-20-plays.csv).
 */
class PredictDriveRealGamesTest {
    private record Game(String home, List<GameTimeline.Play> plays) {}

    @Test
    void realGamesSplitIntoDrivesThatEndTheWayThePlaysSay() throws IOException {
        Map<String, Game> games = games();
        assertThat(games).hasSize(11);
        for (Map.Entry<String, Game> entry : games.entrySet()) {
            List<PredictDriveMode.Drive> drives = PredictDriveMode.drives(entry.getValue().plays(), entry.getValue().home());
            Map<PredictDriveMode.Ending, Integer> endings = new EnumMap<>(PredictDriveMode.Ending.class);
            for (PredictDriveMode.Drive drive : drives) {
                if (drive.ending != null) endings.merge(drive.ending, 1, Integer::sum);
            }
            Map<String, Integer> plays = new HashMap<>();
            for (GameTimeline.Play play : entry.getValue().plays()) plays.merge(kind(play.type()), 1, Integer::sum);
            int takeaways = plays.getOrDefault("takeaway", 0) + plays.getOrDefault("missed field goal", 0);
            int turnovers = endings.getOrDefault(PredictDriveMode.Ending.TURNOVER, 0);

            assertThat(drives).as(entry.getKey()).hasSizeBetween(14, 30);
            assertThat(endings.getOrDefault(PredictDriveMode.Ending.PUNT, 0)).as(entry.getKey() + " punts")
                    .isEqualTo(plays.getOrDefault("punt", 0));
            assertThat(endings.getOrDefault(PredictDriveMode.Ending.FIELD_GOAL, 0)).as(entry.getKey() + " field goals")
                    .isEqualTo(plays.getOrDefault("field goal", 0));
            assertThat(endings.getOrDefault(PredictDriveMode.Ending.TOUCHDOWN, 0)).as(entry.getKey() + " touchdowns")
                    .isEqualTo(plays.getOrDefault("touchdown", 0));
            assertThat(turnovers).as(entry.getKey() + " turnovers: takeaways, missed kicks, and a few on downs")
                    .isBetween(takeaways, takeaways + 3);
            assertThat(endings).as(entry.getKey()).doesNotContainKey(PredictDriveMode.Ending.UNCLEAR);
        }
    }

    /** What a play shows about how a drive ended, by its provider type. */
    private static String kind(String type) {
        String t = type.toLowerCase(Locale.ROOT);
        if (t.contains("punt")) return "punt";
        if (t.equals("field goal good")) return "field goal";
        if (t.contains("field goal")) return "missed field goal";
        if (t.equals("passing touchdown") || t.equals("rushing touchdown")) return "touchdown";
        if (t.contains("interception") || t.contains("(opponent)") || t.contains("opp fumble")
                || t.contains("return touchdown")) return "takeaway";
        return "other";
    }

    private static Map<String, Game> games() throws IOException {
        Map<String, Game> games = new LinkedHashMap<>();
        try (InputStream in = PredictDriveRealGamesTest.class.getResourceAsStream(
                "/fixtures/balldontlie/nfl-2026-12-20-plays.csv")) {
            String[] lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n");
            for (int i = 1; i < lines.length; i++) {
                String[] f = lines[i].split(",", -1);
                Game game = games.computeIfAbsent(f[0], key -> new Game(f[1], new ArrayList<>()));
                game.plays().add(new GameTimeline.Play(Long.parseLong(f[2]), Instant.parse(f[3]), integer(f[4]),
                        "t".equals(f[5]), integer(f[6]), integer(f[7]), integer(f[8]), List.of(), f[9],
                        f[10].isEmpty() ? null : f[10]));
            }
        }
        return games;
    }

    private static Integer integer(String value) {
        return value.isEmpty() ? null : Integer.valueOf(value);
    }
}

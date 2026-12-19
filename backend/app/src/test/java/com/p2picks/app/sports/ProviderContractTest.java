package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Real provider responses (trimmed fixtures from the recordings) must still match the provider's published specs
 * (dated copies in api/providers), and our parser must accept them. A failure here means the provider or its
 * spec changed: re-download the spec, re-check the mapping in the {@code BallDontLie*} dataset classes, and update the fixtures.
 */
class ProviderContractTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @ParameterizedTest
    @CsvSource({
        "/providers/balldontlie/nba-2026-12-19.yml, NBAGame, nba-games.json",
        "/providers/balldontlie/nba-2026-12-19.yml, NBAStats, nba-stats.json",
        "/providers/balldontlie/nfl-2026-12-19.yml, NFLGame, nfl-games.json",
        "/providers/balldontlie/nfl-2026-12-19.yml, NFLStats, nfl-stats.json",
        "/providers/balldontlie/nba-2026-12-19.yml, NBABoxScore, nba-box-scores.json",
        "/providers/balldontlie/nba-2026-12-19.yml, NBAPlay, nba-plays.json",
        "/providers/balldontlie/nfl-2026-12-19.yml, NFLPlay, nfl-plays.json",
        "/providers/balldontlie/nba-2026-12-19.yml, NBABettingOdd, nba-odds.json",
        "/providers/balldontlie/nfl-2026-12-19.yml, NFLBettingOdd, nfl-odds.json",
        "/providers/balldontlie/nba-2026-12-19.yml, NBAPlayerProp, nba-player-props.json",
        "/providers/balldontlie/nfl-2026-12-19.yml, NFLPlayerProp, nfl-player-props.json",
        "/providers/balldontlie/nba-2026-12-19.yml, NBAPlayerInjury, nba-injuries.json",
        "/providers/balldontlie/nfl-2026-12-19.yml, NFLPlayerInjury, nfl-injuries.json",
    })
    void recordedResponsesMatchTheSavedSpec(String spec, String schema, String fixture) throws IOException {
        JsonSchema validator = schema(spec, schema);
        JsonNode rows = fixture(fixture).path("data");
        assertThat(rows.size()).isPositive();
        for (JsonNode row : rows) {
            assertThat(validator.validate(row)).as("%s row %s", fixture, row.path("id")).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"nba-games.json, NBA", "nfl-games.json, NFL"})
    void everyRecordedGameParses(String fixture, League league) throws IOException {
        for (JsonNode game : fixture(fixture).path("data")) {
            FeedGame parsed = league == League.NBA ? BallDontLieGames.nba(game) : BallDontLieGames.nfl(game);
            assertThat(parsed).as("%s game %s", fixture, game.path("id")).isNotNull();
            assertThat(parsed.providerState()).isEqualTo(game.path("status_state").asText());
            if (parsed.status() == GameStatus.FINAL) {
                // Final games report every period, and the periods add up to the final score.
                for (FeedGame.Team team : List.of(parsed.home(), parsed.away())) {
                    assertThat(team.periods()).hasSizeGreaterThanOrEqualTo(4);
                    assertThat(team.periods().stream().mapToInt(Integer::intValue).sum()).isEqualTo(team.score());
                }
            }
            if (parsed.status() == GameStatus.SCHEDULED) assertThat(parsed.home().periods()).isEmpty();
        }
    }

    @org.junit.jupiter.api.Test
    void recordedStatRowsMapToCanonicalStats() throws IOException {
        List<StatLine> nba = new java.util.ArrayList<>();
        for (JsonNode row : fixture("nba-stats.json").path("data")) nba.add(StatLine.nba(row));
        // A starter with minutes, and a player listed with "0" minutes who didn't play.
        StatLine starter = nba.stream().filter(line -> line.player().lastName().equals("George")).findFirst()
                .orElseThrow();
        assertThat(starter.played()).isTrue();
        assertThat(starter.stats()).containsEntry("points", 14).containsEntry("rebounds", 1)
                .containsEntry("assists", 5).containsEntry("threes", 3).containsEntry("stocks", 1);
        assertThat(starter.player().teamAbbreviation()).isEqualTo("WAS");
        assertThat(nba).anySatisfy(line -> assertThat(line.played()).isFalse());
        for (JsonNode row : fixture("nfl-stats.json").path("data")) {
            StatLine line = StatLine.nfl(row);
            assertThat(line.played()).isTrue();
            assertThat(line.stats().keySet()).containsExactlyInAnyOrder("passing_yards", "rushing_yards",
                    "receiving_yards", "receptions", "touchdowns", "field_goals", "extra_points");
            assertThat(line.stats().get("field_goals")).isEqualTo(row.path("field_goals_made").asInt(0));
            assertThat(line.stats().get("extra_points")).isEqualTo(row.path("extra_points_made").asInt(0));
            assertThat(line.player().position()).isNotBlank();
        }
        assertThat(StatLine.minutesPlayed("00:00")).isFalse();
        assertThat(StatLine.minutesPlayed("0:12")).isTrue();
    }

    @org.junit.jupiter.api.Test
    void aFumbledKickReturnedForAScoreCountsOnce() throws IOException {
        // As recorded 2026-12-19 (game 1392418): one touchdown, in both fields; the score had it once.
        JsonNode row = new ObjectMapper().readTree("""
                {"player": {"id": 1, "first_name": "Troy", "last_name": "Dye", "position_abbreviation": "LB"},
                 "team": {"id": 17, "abbreviation": "LAC"}, "game": {"id": 1392418},
                 "kick_return_touchdowns": 1, "fumbles_touchdowns": 1, "interception_touchdowns": 1}
                """);
        assertThat(StatLine.nfl(row).stats()).containsEntry("touchdowns", 2);
    }

    @org.junit.jupiter.api.Test
    void recordedLiveBoxScoresMapToAGameAndItsPlayersLines() throws IOException {
        List<LiveBoxScoreFeed.LiveBoxScore> scores = BallDontLieBoxScores.parse(fixture("nba-box-scores.json").path("data"));
        assertThat(scores).hasSize(1);
        LiveBoxScoreFeed.LiveBoxScore score = scores.getFirst();
        assertThat(score.game().id()).isEqualTo("NBA-21718091");
        assertThat(score.game().status()).isEqualTo(GameStatus.FINAL);
        assertThat(score.game().home().score()).isEqualTo(123);
        assertThat(score.lines()).hasSize(4).allSatisfy(line -> {
            assertThat(line.gameProviderId()).isEqualTo("21718091");
            assertThat(line.player().teamAbbreviation()).isIn("PHI", "TOR");
            assertThat(line.stats()).containsKeys("points", "rebounds", "assists", "threes", "stocks");
        });
        assertThat(score.lines()).anySatisfy(line -> assertThat(line.played()).isFalse());
    }

    @org.junit.jupiter.api.Test
    void recordedPlaysMapInOrderOncePerPlay() throws IOException {
        List<FeedPlay> nba = BallDontLiePlays.parse(League.NBA, fixture("nba-plays.json").path("data"));
        // The sample lists plays 2 and 3 twice; each counts once.
        assertThat(nba).extracting(FeedPlay::order).containsExactly(1L, 2L, 3L, 4L, 8L, 12L, 14L, 16L, 610L);
        FeedPlay three = nba.get(1);
        assertThat(three.scoring()).isTrue();
        assertThat(three.scoreValue()).isEqualTo(3);
        assertThat(three.teamAbbreviation()).isEqualTo("DET");
        assertThat(three.awayScore()).isEqualTo(3);
        assertThat(three.participants()).containsExactly("1028240128", "56677826");
        assertThat(three.gameProviderId()).isEqualTo("21718092");
        assertThat(nba.getLast().teamAbbreviation()).as("end of game has no team").isNull();

        List<FeedPlay> nfl = BallDontLiePlays.parse(League.NFL, fixture("nfl-plays.json").path("data"));
        assertThat(nfl).extracting(FeedPlay::providerId)
                .containsExactly("40187305240", "40187305263", "40187305288", "401873052110", "401873052598");
        FeedPlay kickoff = nfl.getFirst();
        assertThat(kickoff.gameProviderId()).isEqualTo("1392352");
        assertThat(kickoff.type()).isEqualTo("Kickoff");
        assertThat(kickoff.clock()).isEqualTo("15:00");
        assertThat(kickoff.scoreValue()).as("NFL plays carry only the scores").isNull();
        assertThat(kickoff.participants()).containsExactly("33934112", "33939999");
        assertThat(kickoff.wallclock()).isEqualTo(java.time.Instant.parse("2026-11-13T01:15:38Z"));
    }

    @org.junit.jupiter.api.Test
    void recordedOddsKeepOnlySportsbookSpreadsAndTotals() throws IOException {
        List<FeedGameLine> nba = BallDontLieLines.parse(League.NBA, fixture("nba-odds.json").path("data"));
        assertThat(nba).as("12 sources less Kalshi and Polymarket").hasSize(10)
                .allSatisfy(line -> assertThat(line.gameProviderId()).isEqualTo("21718095"));
        assertThat(nba).extracting(FeedGameLine::homeSpread).extracting(java.math.BigDecimal::toPlainString)
                .contains("7.5", "8.5", "8");
        assertThat(nba).extracting(FeedGameLine::total).extracting(java.math.BigDecimal::toPlainString)
                .contains("219.5", "219", "218").doesNotContain("217.5");
        List<FeedGameLine> nfl = BallDontLieLines.parse(League.NFL, fixture("nfl-odds.json").path("data"));
        assertThat(nfl).isNotEmpty().allSatisfy(line -> {
            assertThat(line.homeSpread()).isNotNull();
            assertThat(line.updatedAt()).isNotNull();
        });
        assertThat(nfl.getFirst().homeSpread().toPlainString()).isEqualTo("-10");
    }

    @org.junit.jupiter.api.Test
    void recordedPropsKeepOnlyOverUnderLinesOnCanonicalStats() throws IOException {
        List<FeedPropLine> props = BallDontLiePropLines.parse(League.NBA, fixture("nba-player-props.json").path("data"));
        // Two sources' points, rebounds and assists, and one source's threes; milestones and combined stats drop.
        assertThat(props).filteredOn(line -> line.playerProviderId().equals("202")).hasSize(7).allSatisfy(
                line -> assertThat(line.gameProviderId()).isEqualTo("21718095"));
        assertThat(props).extracting(FeedPropLine::stat)
                .containsOnly("points", "rebounds", "assists", "threes", "stocks");
        assertThat(props).filteredOn(line -> line.stat().equals("points"))
                .extracting(line -> line.line().toPlainString()).containsOnly("9.5");
        // Steals plus blocks has its own over/under market (recorded 2026-12-19).
        assertThat(props).filteredOn(line -> line.stat().equals("stocks"))
                .extracting(FeedPropLine::playerProviderId, line -> line.line().toPlainString())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("132", "1.5"));
    }

    @org.junit.jupiter.api.Test
    void recordedNflPropsKeepReceivingYardsAndReceptions() throws IOException {
        List<FeedPropLine> props = BallDontLiePropLines.parse(League.NFL, fixture("nfl-player-props.json").path("data"));
        // Two sources each; the anytime touchdown and yardage milestones, and the combined yards line, drop.
        assertThat(props).hasSize(4).allSatisfy(line -> {
            assertThat(line.playerProviderId()).isEqualTo("464");
            assertThat(line.gameProviderId()).isEqualTo("1392426");
        });
        assertThat(props).extracting(FeedPropLine::stat)
                .containsExactlyInAnyOrder("receiving_yards", "receiving_yards", "receptions", "receptions");
    }

    @org.junit.jupiter.api.Test
    void recordedInjuriesMapToFourStatuses() throws IOException {
        List<FeedInjury> nba = BallDontLieInjuries.parse(League.NBA, fixture("nba-injuries.json").path("data"));
        assertThat(nba).as("Available isn't a report").extracting(FeedInjury::status).containsExactly(
                FeedInjury.Status.OUT, FeedInjury.Status.QUESTIONABLE, FeedInjury.Status.QUESTIONABLE,
                FeedInjury.Status.PROBABLE);
        assertThat(nba.getFirst().playerProviderId()).isEqualTo("38017730");
        assertThat(nba.getFirst().returnDate()).isEqualTo(java.time.LocalDate.parse("2026-11-18"));
        assertThat(nba.getFirst().note()).startsWith("Barlow (back)").hasSizeLessThanOrEqualTo(FeedInjury.MAX_NOTE);
        List<FeedInjury> nfl = BallDontLieInjuries.parse(League.NFL, fixture("nfl-injuries.json").path("data"));
        assertThat(nfl).extracting(FeedInjury::status).containsExactly(FeedInjury.Status.OUT,
                FeedInjury.Status.OUT, FeedInjury.Status.OUT, FeedInjury.Status.OUT, FeedInjury.Status.OUT,
                FeedInjury.Status.QUESTIONABLE);
        assertThat(nfl.getFirst().reportedAt()).isEqualTo(java.time.Instant.parse("2026-08-31T23:13:00Z"));
    }

    static JsonSchema schema(String spec, String name) throws IOException {
        try (InputStream input = Objects.requireNonNull(ProviderContractTest.class.getResourceAsStream(spec), spec)) {
            JsonNode contract = new ObjectMapper(new YAMLFactory()).readTree(input);
            // Known deviation (2026-11-14): real NFL responses send null for fields the spec types as plain values,
            // e.g. passing_yards for a player with no attempts or home_team_ot without overtime; and per-attempt
            // averages (yards_per_*) typed as integers are decimals. Totals stay strict integers.
            if (spec.contains("/nfl-")) allowNulls(contract.path("components").path("schemas"));
            // Known NBA deviations (GOAT trial samples, 2026-11-13): plays send null score_value on non-scoring
            // plays and a null team on "End Game"; injuries a null return_date; players null draft fields
            // (undrafted); props more prop types (double_double, points_rebounds, ...) and sources than the spec
            // enumerates.
            if (spec.contains("/nba-")) {
                JsonNode schemas = contract.path("components").path("schemas");
                for (String lenient : List.of("NBAPlay", "NBAPlayer", "NBAPlayerInjury")) allowNulls(schemas.path(lenient));
                ObjectNode play = (ObjectNode) schemas.path("NBAPlay").path("properties");
                play.set("team", JSON.createObjectNode().set("anyOf", JSON.createArrayNode()
                        .add(play.get("team")).add(JSON.createObjectNode().put("type", "null"))));
                ObjectNode prop = (ObjectNode) schemas.path("NBAPlayerProp").path("properties");
                ((ObjectNode) prop.path("prop_type")).remove("enum");
                ((ObjectNode) prop.path("vendor")).remove("enum");
            }
            ObjectNode schema = JSON.createObjectNode();
            schema.put("$ref", "#/components/schemas/" + name);
            schema.set("components", contract.path("components"));
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schema);
        }
    }

    /** Lets every typed property in these schemas also be null, and averages be decimals. */
    private static void allowNulls(JsonNode node) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            JsonNode properties = object.get("properties");
            if (properties != null && properties.isObject()) {
                properties.fieldNames().forEachRemaining(field -> {
                    JsonNode property = properties.get(field);
                    if (field.startsWith("yards_per_") && property.path("type").asText().equals("integer")) {
                        ((ObjectNode) property).put("type", "number");
                    }
                });
            }
            JsonNode type = object.get("type");
            if (type != null && type.isTextual() && !type.asText().equals("null")) {
                object.set("type", JSON.createArrayNode().add(type.asText()).add("null"));
            }
            object.elements().forEachRemaining(ProviderContractTest::allowNulls);
        } else if (node.isArray()) {
            node.elements().forEachRemaining(ProviderContractTest::allowNulls);
        }
    }

    static JsonNode fixture(String name) throws IOException {
        try (InputStream input = Objects.requireNonNull(
                ProviderContractTest.class.getResourceAsStream("/fixtures/balldontlie/" + name), name)) {
            return JSON.readTree(input);
        }
    }
}

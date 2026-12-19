package com.p2picks.app.betbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The owner's nickname table: sloppy answers are harmless. */
class NicknamesTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void sharedAndRepeatedAliasesAreSkipped() throws Exception {
        Nicknames nicknames = new Nicknames(json.readTree("""
                {"players": {"NBA-1": ["Joker", "Nikola", "Big Honey"], "NBA-2": ["Big Honey", "Ant-Man"]},
                 "teams": {"NBA:MIN": ["Wolves"]}}
                """));
        // "Nikola" repeats a real name; "Big Honey" belongs to two players, so neither gets it.
        assertThat(nicknames.player("NBA-1", "Nikola Jokic")).containsExactly("joker");
        assertThat(nicknames.player("NBA-2", "Anthony Edwards")).containsExactly("ant man");
        assertThat(nicknames.team("NBA:MIN")).containsExactly("wolves");
        assertThat(nicknames.player("NBA-3", "Nobody")).isEmpty();
    }

    @Test
    void theShippedTableLoads() throws Exception {
        Nicknames shipped = new Nicknames(json);
        assertThat(shipped.playerCount()).isGreaterThan(100);
        assertThat(shipped.team("NFL:SF")).contains("niners");
        assertThat(shipped.player("NBA-246", "Nikola Jokic")).contains("joker");
    }
}

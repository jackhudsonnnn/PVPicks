package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProposeRulesTest {
    private static final ProposeRules.Settings OPEN =
            new ProposeRules.Settings(false, true, "everyone", "everyone", List.of(), List.of());
    private static final ProposeRules.Viewer MEMBER = new ProposeRules.Viewer(false, true);

    @Test
    void anOpenTableLetsAMemberProposeEveryModeAndLeague() {
        var betting = ProposeRules.betting(OPEN, MEMBER);
        assertThat(betting.pickReason()).isNull();
        assertThat(betting.proposeReason()).isNull();
        assertThat(betting.modes()).extracting(ProposeRules.Choice::id).containsExactlyElementsOf(BetTypes.MODES.keySet());
        assertThat(betting.modes()).allMatch(ProposeRules.Choice::available);
        assertThat(betting.leagues()).allMatch(ProposeRules.Choice::available);
    }

    @Test
    void betsTurnedOffForYouBlockPickingAndEveryMode() {
        var betting = ProposeRules.betting(OPEN, new ProposeRules.Viewer(false, false));
        assertThat(betting.pickReason()).isEqualTo("A host turned off betting for you at this table.");
        assertThat(betting.modes()).allMatch(mode -> mode.reason().equals(betting.pickReason()));
    }

    @Test
    void hostsOnlyAndModeSwitchesSayWhichSwitch() {
        var hostsOnly = new ProposeRules.Settings(true, true, "everyone", "everyone", List.of(), List.of());
        assertThat(ProposeRules.proposeBlock(hostsOnly, MEMBER)).contains("Only hosts can start bets at this table.");
        assertThat(ProposeRules.proposeBlock(hostsOnly, new ProposeRules.Viewer(true, true))).isEmpty();

        var switches = new ProposeRules.Settings(false, false, "off", "hosts", List.of("spreads"), List.of());
        assertThat(ProposeRules.modeBlock("u2pick", switches, MEMBER)).contains("A host turned off U2Pick at this table.");
        assertThat(ProposeRules.modeBlock("jackblack", switches, MEMBER))
                .contains("A host turned off Jackblack at this table.");
        assertThat(ProposeRules.modeBlock("holdem", switches, MEMBER))
                .contains("Only hosts can propose Hold'em at this table.");
        assertThat(ProposeRules.modeBlock("spreads", switches, MEMBER)).contains("A host turned off Spreads at this table.");
        assertThat(ProposeRules.modeBlock("totals", switches, MEMBER)).isEmpty();
    }

    @Test
    void leaguesAndAllSportsOff() {
        var nbaOff = new ProposeRules.Settings(false, true, "everyone", "everyone", List.of(), List.of("NBA"));
        assertThat(ProposeRules.leagueBlock("NBA", nbaOff)).contains("A host turned off NBA bets at this table.");
        assertThat(ProposeRules.leagueBlock("NFL", nbaOff)).isEmpty();
        var leaguesOff = new ProposeRules.Settings(false, true, "everyone", "everyone", List.of(), BetTypes.LEAGUES);
        assertThat(ProposeRules.modeBlock("totals", leaguesOff, MEMBER))
                .contains("A host turned off sports bets at this table.");
        var modesOff = new ProposeRules.Settings(false, true, "everyone", "everyone",
                List.copyOf(BetTypes.SPORTS_MODES.keySet()), List.of());
        assertThat(ProposeRules.leagueBlock("NFL", modesOff)).contains("A host turned off sports bets at this table.");
    }
}

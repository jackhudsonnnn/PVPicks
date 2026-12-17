package com.p2picks.app.bets;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/**
 * What a card game's setup offers, for {@code GET /modes}: each number's range, and the rules a new game starts with
 * (in the proposal's {@code rules} shape). {@code stackBigBlinds} is Hold'em's stack, in big blinds.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record CardGameSettings(Range decisionSec, Range players, Integer stackBigBlinds, Map<String, Object> defaults) {
    record Range(int min, int max) {}
}

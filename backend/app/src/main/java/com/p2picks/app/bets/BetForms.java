package com.p2picks.app.bets;

import com.p2picks.app.common.CountRule;
import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.OptionsRule;
import com.p2picks.app.common.TextRule;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** A U2Pick's question and options, checked by {@link U2PickDefinition} and hinted live in the proposal form. */
@Component
class BetForms implements FormRules {
    static final TextRule U2PICK_QUESTION = new TextRule(1, 120, "Write what you're betting on.",
            "Keep the question to 120 characters or fewer.");
    /** "No guess" is how a player sits a U2Pick out, so it can't be an option. */
    static final OptionsRule U2PICK_OPTIONS = new OptionsRule(
            new CountRule(2, 6, "Add at least two options.", "Use 6 options or fewer."),
            new TextRule(1, 40, "Fill in each option.", "Keep options to 40 characters or fewer."),
            "Each option needs to be different.", List.of("no guess"),
            "\"No guess\" means sitting out, so it can't be an option.");

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("u2pickQuestion", U2PICK_QUESTION, "u2pickOptions", U2PICK_OPTIONS);
    }
}

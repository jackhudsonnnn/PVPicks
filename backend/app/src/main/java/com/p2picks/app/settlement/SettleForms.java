package com.p2picks.app.settlement;

import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.PostgresText;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.TextRule;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The optional note on a settle, a mark as settled or a rejection: the other person sees it with that settle. */
@Component
class SettleForms implements FormRules {
    static final TextRule NOTE = new TextRule(0, 300, "", "Keep notes to 300 characters.", null, null,
            "Optional. Only the two of you see it, with this settle-up.");

    /** A trimmed note, or null when it's empty; refused when it's too long or abusive. */
    static String note(String raw) {
        if (raw == null) return null;
        String note = PostgresText.trim(raw);
        if (!PostgresText.valid(note)) throw new com.p2picks.app.common.JsonBodies.Unreadable();
        NOTE.problem(note).ifPresent(problem -> {
            throw new Refusal(400, "bad_request", problem);
        });
        if (AbusiveLanguage.contains(note)) throw new Refusal(400, "abusive_language", AbusiveLanguage.MESSAGE);
        return note.isEmpty() ? null : note;
    }

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("settleNote", NOTE);
    }
}

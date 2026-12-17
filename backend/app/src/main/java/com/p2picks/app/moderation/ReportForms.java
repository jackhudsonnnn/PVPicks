package com.p2picks.app.moderation;

import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.TextRule;
import java.util.Map;
import org.springframework.stereotype.Component;

/** A report's note: optional, except that "Other" needs one to say what happened. */
@Component
class ReportForms implements FormRules {
    static final TextRule NOTE = new TextRule(0, 500, "", "Keep it to 500 characters.");
    static final TextRule OTHER_NOTE = new TextRule(1, 500, "Tell us what happened.", "Keep it to 500 characters.");

    static TextRule note(String reason) {
        return reason.equals("other") ? OTHER_NOTE : NOTE;
    }

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("reportNote", NOTE, "reportNoteOther", OTHER_NOTE);
    }
}

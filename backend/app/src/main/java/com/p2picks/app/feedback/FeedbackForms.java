package com.p2picks.app.feedback;

import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.TextRule;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Guide feedback: the message, and an optional link (a GIF's address, say). */
@Component
class FeedbackForms implements FormRules {
    static final TextRule TEXT = new TextRule(10, 1000, "Write at least 10 characters.",
            "Keep it under 1000 characters.");
    static final TextRule LINK = new TextRule(0, 4000, "", "That link is too long.", "https?://\\S+",
            "Links start with http:// or https://");

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("feedbackText", TEXT, "feedbackLink", LINK);
    }
}

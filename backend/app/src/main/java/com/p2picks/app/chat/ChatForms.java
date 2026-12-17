package com.p2picks.app.chat;

import com.p2picks.app.common.CountRule;
import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.OptionsRule;
import com.p2picks.app.common.TextRule;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Chat messages and polls: what the send and poll endpoints accept, and what the app's composer hints say. */
@Component
class ChatForms implements FormRules {
    static final TextRule MESSAGE = new TextRule(1, 2000, "Write a message first.",
            "Keep messages to 2000 characters or fewer.");
    static final TextRule POLL_QUESTION = new TextRule(1, 200, "Ask a question first.",
            "Keep the question to 200 characters or fewer.");
    static final OptionsRule POLL_OPTIONS = new OptionsRule(
            new CountRule(2, 6, "Add at least two options.", "A poll has at most 6 options."),
            new TextRule(1, 80, "Fill in each option.", "Keep each option to 80 characters or fewer."),
            "Each option has to be different.", List.of(), null);

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("chatMessage", MESSAGE, "pollQuestion", POLL_QUESTION, "pollOptions", POLL_OPTIONS);
    }
}

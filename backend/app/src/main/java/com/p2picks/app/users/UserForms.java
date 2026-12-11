package com.p2picks.app.users;

import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.TextRule;
import java.util.Map;
import org.springframework.stereotype.Component;

/** A username: 3 to 15 lowercase letters, numbers or underscores (sign-in lowercases what's typed). */
@Component
class UserForms implements FormRules {
    static final TextRule USERNAME = new TextRule(3, 15, "Use at least 3 characters.", "Use 15 characters or fewer.",
            "[a-z0-9_]+", "Use only letters, numbers and underscores.");

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("username", USERNAME);
    }
}

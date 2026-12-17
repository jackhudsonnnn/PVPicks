package com.p2picks.app.users;

import com.p2picks.app.common.Usernames;
import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.TextRule;
import java.util.Map;
import org.springframework.stereotype.Component;

/** A username: 3 to 15 lowercase letters, numbers or underscores (sign-in lowercases what's typed). */
@Component
class UserForms implements FormRules {
    static final TextRule USERNAME = Usernames.RULE;

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("username", USERNAME);
    }
}

package com.p2picks.app.security;

import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The password form's length hint; the rest of {@link PasswordPolicy} is checked when it's sent. */
@Component
class PasswordForms implements FormRules {
    @Override
    public Map<String, FormRule> rules() {
        return Map.of("password", PasswordPolicy.LENGTH);
    }
}

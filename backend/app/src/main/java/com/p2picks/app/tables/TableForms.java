package com.p2picks.app.tables;

import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.common.TextRule;
import java.util.Map;
import org.springframework.stereotype.Component;

/** A table's name: 1 to 14 characters so it fits a table card (the database checks the length too). */
@Component
class TableForms implements FormRules {
    static final TextRule NAME = new TextRule(1, 14, "Give the table a name.",
            "Keep the name to 14 characters or fewer.");

    @Override
    public Map<String, FormRule> rules() {
        return Map.of("tableName", NAME);
    }
}

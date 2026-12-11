package com.p2picks.app.common;

import java.util.Map;

/** A module's form rules by field name, for {@code GET /config}. Each module that takes text from players has one. */
public interface FormRules {
    Map<String, FormRule> rules();
}

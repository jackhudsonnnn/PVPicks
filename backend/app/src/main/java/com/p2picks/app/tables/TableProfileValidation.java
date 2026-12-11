package com.p2picks.app.tables;

import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.lang.UProperty;
import com.p2picks.app.common.ApiErrors;
import com.p2picks.app.common.PostgresText;
import java.util.Optional;

final class TableProfileValidation {
    private TableProfileValidation() {}

    /** Why a trimmed table name can't be used ({@link TableForms#NAME}), or empty; text PostgreSQL can't store is
     * unreadable. */
    static Optional<String> nameProblem(String name) {
        if (!PostgresText.valid(name)) return Optional.of(ApiErrors.UNREADABLE);
        return TableForms.NAME.problem(name);
    }

    static boolean validEmoji(String emoji) {
        return UCharacter.hasBinaryProperty(emoji, UProperty.RGI_EMOJI);
    }
}

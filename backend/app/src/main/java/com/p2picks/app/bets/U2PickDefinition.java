package com.p2picks.app.bets;

import com.p2picks.app.common.PostgresText;
import com.p2picks.app.common.Refusal;
import java.util.List;
import java.util.Objects;

/**
 * A U2Pick's question and options, trimmed and held to {@link BetForms}: a question or options the player can fix is a
 * 400 with the rule's message; text PostgreSQL can't store (only a broken client sends it) is unreadable.
 */
public record U2PickDefinition(String question, List<String> choices) {
    public U2PickDefinition {
        Objects.requireNonNull(question, "question");
        Objects.requireNonNull(choices, "choices");
        question = PostgresText.trim(question);
        if (choices.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("Invalid U2Pick choice");
        List<String> trimmed = choices.stream().map(PostgresText::trim).toList();
        if (!PostgresText.valid(question) || !trimmed.stream().allMatch(PostgresText::valid)) {
            throw new IllegalArgumentException("Invalid U2Pick text");
        }
        String asked = question;
        BetForms.U2PICK_QUESTION.problem(asked).or(() -> BetForms.U2PICK_OPTIONS.problem(trimmed)).ifPresent(problem -> {
            throw new Refusal(400, "bad_request", problem);
        });
        choices = trimmed;
    }
}

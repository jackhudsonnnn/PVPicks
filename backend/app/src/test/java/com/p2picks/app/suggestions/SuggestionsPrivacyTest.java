package com.p2picks.app.suggestions;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.PrivacyPage;
import org.junit.jupiter.api.Test;

class SuggestionsPrivacyTest {
    @Test
    void suggestedBetsAreKeptAsLongAsThePrivacyPageSays() {
        assertThat(PrivacyPage.text()).contains("Suggested bets shown to you are kept for "
                + SuggestionRetention.RETENTION.toDays() + " days. One you send stays with its bet.");
    }

    @Test
    void deletingAnAccountDeletesTheSuggestionsShownToIt() {
        assertThat(PrivacyPage.text()).contains("the bets you typed and the suggested bets shown to you");
        assertThat(PrivacyPage.read("backend/app/src/main/java/com/p2picks/app/accounts/AccountDeletionService.java"))
                .contains("suggestions.deleted(");
        assertThat(PrivacyPage.read(
                "backend/app/src/main/java/com/p2picks/app/suggestions/SuggestionAccountCleanup.java"))
                .contains("DELETE FROM suggestions WHERE viewer_id");
    }
}

package com.p2picks.app.betbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.PrivacyPage;
import org.junit.jupiter.api.Test;

class BetBoxPrivacyTest {
    @Test
    void typedBetsAreKeptAsLongAsThePrivacyPageSaysWithoutEmails() {
        assertThat(PrivacyPage.text()).contains("The bets you type are kept for " + BetBoxRetention.RETENTION.toDays()
                + " days, with any email address in them removed.");
        assertThat(BetBoxText.forLog("ping me at pat.smith+bets@example.co.uk")).doesNotContain("@")
                .contains("[email]");
    }

    @Test
    void theModelsAreAskedNotToKeepWhatTheyreSent() {
        assertThat(PrivacyPage.text()).contains("used only through providers that don't keep what they're sent");
        String source = PrivacyPage.read("backend/app/src/main/java/com/p2picks/app/betbox/OpenRouterModels.java");
        assertThat(count(source, "putObject(\"provider\")")).as("every request body's provider settings")
                .isEqualTo(count(source, "put(\"data_collection\", \"deny\")")).isPositive();
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }
}

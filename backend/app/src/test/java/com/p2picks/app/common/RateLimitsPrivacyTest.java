package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.PrivacyPage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RateLimitsPrivacyTest {
    @Test
    void anAddressIsCountedForUpToAnHour() {
        // Signed-out requests count by address, under any rule: the longest window bounds how long one is kept.
        List<RateLimits.Rule> rules = new ArrayList<>(RateLimits.RULES);
        rules.add(RateLimits.BACKSTOP);
        rules.add(RateLimits.READ_BACKSTOP);
        assertThat(rules).allSatisfy(rule -> assertThat(rule.window()).as(rule.bucket())
                .isLessThanOrEqualTo(Duration.ofHours(1)));
        assertThat(PrivacyPage.text()).contains("counting attempts for abuse limits (for up to an hour)");
    }
}

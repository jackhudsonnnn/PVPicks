package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.PrivacyPage;
import org.junit.jupiter.api.Test;

class SessionsPrivacyTest {
    @Test
    void sessionsEndWhenThePrivacyPageSays() {
        assertThat(PrivacyPage.text()).contains("Sessions end after " + Sessions.Lifetime.PLAYER.duration.toDays()
                + " days without use, and " + Sessions.MAX_AGE.toDays() + " days after you sign in");
    }
}

package com.p2picks.app.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.PrivacyPage;
import org.junit.jupiter.api.Test;

class PerfRecorderPrivacyTest {
    @Test
    void pageTimingsAreKeptAsLongAsThePrivacyPageSays() {
        assertThat(PrivacyPage.text()).contains("anonymous page timings to find slow screens (kept for "
                + PerfRecorder.RETENTION.toDays() + " days)");
    }
}

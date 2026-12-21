package com.p2picks.app.tables;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.PrivacyPage;
import org.junit.jupiter.api.Test;

class ArchiveRetentionPrivacyTest {
    @Test
    void archivedChatIsDeletedWhenThePrivacyPageSays() {
        assertThat(ArchiveRetention.RETENTION.toDays()).isEqualTo(365);
        assertThat(PrivacyPage.text()).contains(
                "An archived table's chat is deleted a year after the table is archived. Its points records stay.");
    }
}

package com.p2picks.app.chat;

/** SQL fragments shared by every chat read, so windows and previews agree on what a viewer sees. */
final class ChatVisibility {
    /** Whether message {@code m} (author {@code author}) is visible to {@code viewer}. */
    static final String VISIBLE = """
            (m.kind IN ('system', 'settlement')
             OR (m.kind IN ('text', 'gif', 'poll') AND author.status <> 'DELETED'
                 AND NOT EXISTS (SELECT 1 FROM blocks b
                                 WHERE b.blocker_id = viewer.id AND b.blocked_id = m.author_id)))
            """;

    /**
     * Message {@code m}'s display text; host events name their subject ({@code subject}) at read time, and
     * "members added" also its second subject ({@code second}): "alex, sam and 3 others were added".
     */
    static final String TEXT = """
            CASE m.system_event
                WHEN 'host_changed' THEN COALESCE(subject.username::text, 'Deleted user') || ' is now the host'
                WHEN 'member_left' THEN COALESCE(subject.username::text, 'Deleted user') || ' left'
                WHEN 'bet_override' THEN COALESCE(subject.username::text, 'Deleted user') || substr(m.text, 7)
                WHEN 'top_up' THEN COALESCE(subject.username::text, 'Deleted user') || substr(m.text, 9)
                WHEN 'members_added' THEN COALESCE(subject.username::text, 'Deleted user') || CASE
                    WHEN m.system_second_subject_id IS NULL THEN ' was added'
                    WHEN split_part(m.text, ' ', 1)::int = 2
                        THEN ' and ' || COALESCE(second.username::text, 'Deleted user') || ' were added'
                    ELSE ', ' || COALESCE(second.username::text, 'Deleted user') || ' and '
                        || (split_part(m.text, ' ', 1)::int - 2)
                        || CASE WHEN split_part(m.text, ' ', 1)::int = 3 THEN ' other' ELSE ' others' END
                        || ' were added'
                END
                ELSE m.text
            END
            """;

    private ChatVisibility() {}
}

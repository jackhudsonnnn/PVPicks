-- beta.11. "alex, sam and 3 others were added". The notice names up to two of the people added, read at display time
-- like the other attributed notices (current username, or Deleted user), so it needs a second subject. The stored
-- text keeps the count: "A member was added" or "<n> members were added".
ALTER TABLE chat_messages ADD COLUMN system_second_subject_id uuid;
ALTER TABLE chat_messages ADD CONSTRAINT chat_messages_system_second_subject_id_fkey
    FOREIGN KEY (system_second_subject_id) REFERENCES users(id);
CREATE INDEX chat_messages_system_second_subject_idx ON chat_messages USING btree (system_second_subject_id)
    WHERE (system_second_subject_id IS NOT NULL);

ALTER TABLE chat_messages DROP CONSTRAINT chat_system_attribution_shape;
ALTER TABLE chat_messages ADD CONSTRAINT chat_system_attribution_shape CHECK (
    ((system_event IS NULL) AND (system_subject_id IS NULL) AND (system_second_subject_id IS NULL))
    OR ((kind = 'system'::text) AND (system_event IS NOT NULL) AND (system_subject_id IS NOT NULL) AND (
        ((system_second_subject_id IS NULL) AND (
            ((system_event = 'host_changed'::text) AND (text = 'A member is now the host'::text))
            OR ((system_event = 'member_left'::text) AND (text = 'A member left'::text))
            OR ((system_event = 'bet_override'::text) AND (text ~~ 'A host %'::text))
            OR ((system_event = 'top_up'::text) AND (text ~~ 'A member was topped up%'::text))
            OR ((system_event = 'members_added'::text) AND (text = 'A member was added'::text))))
        OR ((system_event = 'members_added'::text) AND (system_second_subject_id IS NOT NULL)
            AND (system_second_subject_id <> system_subject_id) AND (text ~ '^([2-9]|[1-9][0-9]{1,3}) members were added$'::text)))));

-- beta.11: past settles list the tickets each one covered, by when their points were recorded at the table.
CREATE INDEX ledger_entries_table_time_idx ON ledger_entries USING btree (table_id, created_at);

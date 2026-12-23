-- beta.8 (forward migration on the beta's data; fold into V1 at the MVP reset). Never edit once on production.

-- The 'bet' chat kind is gone: tickets live in the table's bets, not in chat. No rows used it.
DELETE FROM chat_messages WHERE kind = 'bet';
ALTER TABLE chat_messages DROP CONSTRAINT chat_message_shape;
ALTER TABLE chat_messages DROP CONSTRAINT chat_messages_kind_check;
ALTER TABLE chat_messages DROP CONSTRAINT chat_messages_bet_id_table_id_fkey;
ALTER TABLE chat_messages DROP COLUMN bet_id;
ALTER TABLE chat_messages ADD CONSTRAINT chat_messages_kind_check
    CHECK (kind = ANY (ARRAY['text'::text, 'gif'::text, 'system'::text, 'settlement'::text, 'poll'::text]));
ALTER TABLE chat_messages ADD CONSTRAINT chat_message_shape CHECK (
    ((kind = 'text') AND (author_id IS NOT NULL) AND (text IS NOT NULL) AND (btrim(text) <> '')
        AND (gif_id IS NULL) AND (session_id IS NULL) AND (poll_options IS NULL))
    OR ((kind = 'gif') AND (author_id IS NOT NULL) AND (gif_id IS NOT NULL) AND (btrim(gif_id) <> '')
        AND (text IS NULL) AND (session_id IS NULL) AND (poll_options IS NULL))
    OR ((kind = 'system') AND (author_id IS NULL) AND (text IS NOT NULL) AND (btrim(text) <> '')
        AND (gif_id IS NULL) AND (session_id IS NULL) AND (poll_options IS NULL))
    OR ((kind = 'settlement') AND (author_id IS NULL) AND (session_id IS NOT NULL)
        AND (text IS NULL) AND (gif_id IS NULL) AND (poll_options IS NULL))
    OR ((kind = 'poll') AND (author_id IS NOT NULL) AND (text IS NOT NULL) AND (btrim(text) <> '')
        AND (poll_options IS NOT NULL) AND (cardinality(poll_options) BETWEEN 2 AND 6)
        AND (array_position(poll_options, NULL::text) IS NULL) AND (gif_id IS NULL) AND (session_id IS NULL)));

-- For you learner (suggested bets Phase 4): one model per table, a Bayesian linear model over the ranking's features.
-- a is its precision matrix (row by row), b its precision-weighted mean; both start from the hand-set weights.
CREATE TABLE suggestion_models (
    table_id uuid NOT NULL,
    version integer NOT NULL,
    a double precision[] NOT NULL,
    b double precision[] NOT NULL,
    updates integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT suggestion_models_pkey PRIMARY KEY (table_id),
    CONSTRAINT suggestion_models_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT suggestion_models_shape_check CHECK (cardinality(a) = cardinality(b) * cardinality(b)),
    CONSTRAINT suggestion_models_updates_check CHECK (updates >= 0)
);

-- The mean score beside the sampled one (score), for judging another ranking offline; whether the impression has
-- taught the table's model (seen long enough, or sent).
ALTER TABLE suggestions ADD COLUMN mean_score double precision;
ALTER TABLE suggestions ADD COLUMN counted boolean DEFAULT false NOT NULL;

-- Thumbs on a bet: each participant's own vote, kept with the bet.
CREATE TABLE bet_votes (
    bet_id uuid NOT NULL,
    user_id uuid NOT NULL,
    vote smallint NOT NULL,
    -- What this vote has taught the table's For you model: 0 when it was over the account's daily cap.
    taught smallint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT bet_votes_pkey PRIMARY KEY (bet_id, user_id),
    CONSTRAINT bet_votes_vote_check CHECK (vote = ANY (ARRAY[-1, 1])),
    CONSTRAINT bet_votes_taught_check CHECK (taught = ANY (ARRAY[-1, 0, 1])),
    CONSTRAINT bet_votes_bet_id_fkey FOREIGN KEY (bet_id) REFERENCES bets(id),
    CONSTRAINT bet_votes_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX bet_votes_user_idx ON bet_votes USING btree (user_id, updated_at);

-- How often each account taught a table's For you model today: sends and thumbs (taught) and tickets looked at and
-- skipped (seen), each capped. Rows older than a couple of days are cleaned up nightly.
CREATE TABLE suggestion_teaching (
    table_id uuid NOT NULL,
    user_id uuid NOT NULL,
    day date NOT NULL,
    taught integer DEFAULT 0 NOT NULL,
    seen integer DEFAULT 0 NOT NULL,
    CONSTRAINT suggestion_teaching_pkey PRIMARY KEY (table_id, user_id, day),
    CONSTRAINT suggestion_teaching_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT suggestion_teaching_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT suggestion_teaching_counts_check CHECK (taught >= 0 AND seen >= 0)
);
CREATE INDEX suggestion_teaching_day_idx ON suggestion_teaching USING btree (day);

-- Suggested bets (owner decision, 2026-12-21): the beta's one exception to "V1 only", so production keeps its data.
-- The Phase 6 clean pass folds this file into V1__baseline.sql. Until it's deployed, edit it in place like V1.

-- suggestions: every ticket served in a table's suggested-bets feed (POST /tables/{tableId}/suggestions), one row per
-- ticket per feed session. The features and score are what ranked it, kept so a later ranking can be judged against
-- what was shown. seen_ms is how long the ticket was on screen (the client reports it; null until it was seen).
-- edited is set when the bet sent from it changed its terms first (its game, config or overtime, in the mode's setup
-- from the ticket's Edit button); the wager and window chips don't count.
-- Unsent rows are deleted after 30 days (suggestions.SuggestionRetention) and with the viewer's account.
CREATE TABLE suggestions (
    id uuid NOT NULL,
    table_id uuid NOT NULL,
    viewer_id uuid NOT NULL,
    feed_session uuid NOT NULL,
    -- The kind of bet, without its line or targets ("spreads:NBA-123"): one per feed session.
    candidate_key text NOT NULL,
    mode text NOT NULL,
    game_id text,
    terms jsonb NOT NULL,
    features double precision[] NOT NULL,
    score double precision NOT NULL,
    "position" integer NOT NULL,
    served_at timestamp with time zone DEFAULT now() NOT NULL,
    seen_ms integer,
    seen_at timestamp with time zone,
    edited boolean DEFAULT false NOT NULL,
    CONSTRAINT suggestions_pkey PRIMARY KEY (id),
    CONSTRAINT suggestions_position_check CHECK (("position" >= 1)),
    CONSTRAINT suggestions_seen_check CHECK (((seen_ms IS NULL) = (seen_at IS NULL)) AND ((seen_ms IS NULL) OR (seen_ms >= 0))),
    CONSTRAINT suggestions_terms_check CHECK ((jsonb_typeof(terms) = 'object'::text)),
    CONSTRAINT suggestions_mode_check CHECK ((mode = ANY (ARRAY['spreads'::text, 'totals'::text, 'player_props'::text, 'king_of_the_hill'::text, 'next_score'::text, 'predict_drive'::text, 'jackblack'::text, 'holdem'::text]))),
    CONSTRAINT suggestions_session_key UNIQUE (viewer_id, feed_session, candidate_key),
    CONSTRAINT suggestions_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT suggestions_viewer_id_fkey FOREIGN KEY (viewer_id) REFERENCES users(id)
);
CREATE INDEX suggestions_session_idx ON suggestions USING btree (viewer_id, feed_session, "position");
CREATE INDEX suggestions_table_served_idx ON suggestions USING btree (table_id, served_at);
CREATE INDEX suggestions_served_idx ON suggestions USING btree (served_at);

-- The suggestion a bet was sent from, if any: at most one bet per suggestion.
ALTER TABLE bets ADD COLUMN suggestion_id uuid;
ALTER TABLE bets ADD CONSTRAINT bets_suggestion_id_fkey FOREIGN KEY (suggestion_id) REFERENCES suggestions(id) ON DELETE SET NULL;
CREATE UNIQUE INDEX bets_suggestion_id_key ON bets USING btree (suggestion_id) WHERE (suggestion_id IS NOT NULL);

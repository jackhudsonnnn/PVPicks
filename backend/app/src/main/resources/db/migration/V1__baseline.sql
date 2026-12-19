-- P2Picks schema baseline. Until the MVP it is edited in place (owner decision, 2026-11-24): every database is wiped
-- when it changes, with no upgrade path. Squashed 2026-11-23 from V1–V47.
-- Tables appear in the order their features arrived, each with its constraints, indexes and triggers.

CREATE EXTENSION IF NOT EXISTS citext WITH SCHEMA public;

COMMENT ON EXTENSION citext IS 'data type for case-insensitive character strings';

CREATE FUNCTION assign_chat_message_position() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Assign the sequence after locking the table, so concurrent commits cannot reorder its messages.
    PERFORM 1 FROM tables WHERE id = NEW.table_id FOR UPDATE;
    NEW.message_order := nextval('chat_message_order_seq');
    NEW.created_at := clock_timestamp();
    RETURN NEW;
END;
$$;

CREATE FUNCTION check_ledger_zero_sum() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF (SELECT COALESCE(sum(delta_cents), 0) FROM ledger_entries WHERE bet_id = NEW.bet_id) <> 0 THEN
        RAISE EXCEPTION 'Ledger entries must sum to zero for bet %', NEW.bet_id
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE FUNCTION lock_ledger_bet() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Serialize writers before checking a bet's deferred zero-sum constraint.
    PERFORM 1 FROM bets WHERE id = NEW.bet_id FOR UPDATE;
    RETURN NEW;
END;
$$;

CREATE FUNCTION protect_chat_message_position() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.table_id, NEW.message_order, NEW.created_at)
       IS DISTINCT FROM ROW(OLD.id, OLD.table_id, OLD.message_order, OLD.created_at) THEN
        RAISE EXCEPTION 'Chat message position is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION protect_settle() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Settles are immutable' USING ERRCODE = '23514';
    END IF;
    IF ROW(NEW.id, NEW.sender_id, NEW.other_id, NEW.kind, NEW.payer_id, NEW.payee_id, NEW.amount_cents,
           NEW.created_at, NEW.reject_by, NEW.note)
       IS DISTINCT FROM
       ROW(OLD.id, OLD.sender_id, OLD.other_id, OLD.kind, OLD.payer_id, OLD.payee_id, OLD.amount_cents,
           OLD.created_at, OLD.reject_by, OLD.note)
       OR (OLD.rejected_at IS NOT NULL AND NEW.rejected_at IS DISTINCT FROM OLD.rejected_at)
       OR (OLD.rejected_at IS NOT NULL AND NEW.reject_note IS DISTINCT FROM OLD.reject_note)
       OR (OLD.accepted_at IS NOT NULL AND NEW.accepted_at IS DISTINCT FROM OLD.accepted_at) THEN
        RAISE EXCEPTION 'Only a settle''s rejection or acceptance can change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION protect_settlement_line_identity() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.settlement_id, NEW.table_id, NEW.host_id, NEW.payer_id,
           NEW.payee_id, NEW.amount_cents, NEW.created_at)
       IS DISTINCT FROM
       ROW(OLD.id, OLD.settlement_id, OLD.table_id, OLD.host_id, OLD.payer_id,
           OLD.payee_id, OLD.amount_cents, OLD.created_at) THEN
        RAISE EXCEPTION 'Settlement line identity and amount are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION reject_account_role_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.role IS DISTINCT FROM OLD.role THEN
        RAISE EXCEPTION 'Account roles cannot be changed' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION reject_ledger_mutation() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'Ledger entries are append-only' USING ERRCODE = '23514';
END;
$$;

CREATE FUNCTION reject_settlement_history_mutation() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'Settlement history is immutable' USING ERRCODE = '23514';
END;
$$;

CREATE SEQUENCE chat_message_order_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

-- users
CREATE TABLE users (
    id uuid NOT NULL,
    username citext,
    hue smallint,
    role text NOT NULL,
    status text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    deleted_at timestamp with time zone,
    -- Google sign-in (production): the account's stable Google subject id, the email Google verified (never shown to
    -- other players; admins see it in a player's logged audit), and when the player confirmed they're 18 or older and agreed to the Terms and Privacy
    -- Policy. All null for demo accounts.
    google_sub text,
    email citext,
    terms_accepted_at timestamp with time zone,
    CONSTRAINT users_google_check CHECK (((google_sub IS NULL) OR (terms_accepted_at IS NOT NULL))),
    CONSTRAINT users_identity_check CHECK ((((status = 'DELETED'::text) AND (deleted_at IS NOT NULL) AND (username IS NULL) AND (hue IS NULL) AND (google_sub IS NULL) AND (email IS NULL)) OR ((status = ANY (ARRAY['ACTIVE'::text, 'FROZEN'::text])) AND (deleted_at IS NULL) AND (username IS NOT NULL) AND ((username)::text ~ '^[a-z0-9_]{3,15}$'::text) AND (hue IS NOT NULL) AND ((hue >= 1) AND (hue <= 5))))),
    CONSTRAINT users_role_check CHECK ((role = ANY (ARRAY['PLAYER'::text, 'ADMIN'::text]))),
    CONSTRAINT users_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'FROZEN'::text, 'DELETED'::text]))),
    CONSTRAINT users_pkey PRIMARY KEY (id),
    CONSTRAINT users_username_key UNIQUE (username),
    CONSTRAINT users_google_sub_key UNIQUE (google_sub)
);
CREATE TRIGGER users_role_immutable BEFORE UPDATE OF role ON users FOR EACH ROW EXECUTE FUNCTION reject_account_role_change();

-- auth_sessions
CREATE TABLE auth_sessions (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    created_at timestamp with time zone NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    -- A player's Google session: each day it's used, it's renewed for another 30 days (security.Sessions).
    renewable boolean DEFAULT false NOT NULL,
    CONSTRAINT auth_sessions_expiry_check CHECK ((expires_at > created_at)),
    CONSTRAINT auth_sessions_revocation_check CHECK (((revoked_at IS NULL) OR (revoked_at >= created_at))),
    CONSTRAINT auth_sessions_pkey PRIMARY KEY (id),
    CONSTRAINT auth_sessions_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX auth_sessions_user_id_idx ON auth_sessions USING btree (user_id);
-- Old sessions are deleted by expiry (security.SessionCleanup).
CREATE INDEX auth_sessions_expires_idx ON auth_sessions USING btree (expires_at);

-- blocks
CREATE TABLE blocks (
    blocker_id uuid NOT NULL,
    blocked_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT blocks_not_self CHECK ((blocker_id <> blocked_id)),
    CONSTRAINT blocks_pkey PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT blocks_blocked_id_fkey FOREIGN KEY (blocked_id) REFERENCES users(id),
    CONSTRAINT blocks_blocker_id_fkey FOREIGN KEY (blocker_id) REFERENCES users(id)
);
CREATE INDEX blocks_blocked_id_idx ON blocks USING btree (blocked_id);

-- follows
CREATE TABLE follows (
    follower_id uuid NOT NULL,
    followee_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT follows_not_self CHECK ((follower_id <> followee_id)),
    CONSTRAINT follows_pkey PRIMARY KEY (follower_id, followee_id),
    CONSTRAINT follows_followee_id_fkey FOREIGN KEY (followee_id) REFERENCES users(id),
    CONSTRAINT follows_follower_id_fkey FOREIGN KEY (follower_id) REFERENCES users(id)
);
CREATE INDEX follows_followee_id_idx ON follows USING btree (followee_id);

-- tables
CREATE TABLE tables (
    id uuid NOT NULL,
    name text NOT NULL,
    emoji text NOT NULL,
    hosts_only_bets boolean DEFAULT false NOT NULL,
    u2pick_enabled boolean DEFAULT true NOT NULL,
    quickpick_code text NOT NULL,
    quickpicks_enabled boolean DEFAULT false NOT NULL,
    quickpick_sharing boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    archived_at timestamp with time zone,
    polls_enabled boolean DEFAULT true NOT NULL,
    jackblack_enabled boolean DEFAULT true NOT NULL,
    holdem_enabled boolean DEFAULT true NOT NULL,
    sports_modes_off text[] DEFAULT '{}'::text[] NOT NULL,
    leagues_off text[] DEFAULT '{}'::text[] NOT NULL,
    points_limit_cents integer,
    CONSTRAINT sharing_requires_quickpicks CHECK (((NOT quickpick_sharing) OR quickpicks_enabled)),
    CONSTRAINT tables_emoji_check CHECK ((btrim(emoji) <> ''::text)),
    CONSTRAINT tables_sports_modes_off_check CHECK ((sports_modes_off <@ ARRAY['spreads'::text, 'totals'::text, 'player_props'::text, 'king_of_the_hill'::text, 'next_score'::text, 'predict_drive'::text])),
    CONSTRAINT tables_leagues_off_check CHECK ((leagues_off <@ ARRAY['NBA'::text, 'NFL'::text])),
    CONSTRAINT tables_name_check CHECK ((btrim(name) <> ''::text)),
    CONSTRAINT tables_name_length CHECK ((char_length(name) <= 14)),
    CONSTRAINT tables_points_limit_check CHECK (((points_limit_cents IS NULL) OR (points_limit_cents >= 0))),
    CONSTRAINT tables_quickpick_code_check CHECK ((quickpick_code ~ '^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$'::text)),
    CONSTRAINT tables_pkey PRIMARY KEY (id),
    CONSTRAINT tables_quickpick_code_key UNIQUE (quickpick_code)
);

-- table_invites
CREATE TABLE table_invites (
    id uuid NOT NULL,
    table_id uuid NOT NULL,
    from_id uuid NOT NULL,
    user_id uuid NOT NULL,
    status text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT table_invites_not_self CHECK ((from_id <> user_id)),
    CONSTRAINT table_invites_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'ACCEPTED'::text, 'DECLINED'::text, 'CANCELLED'::text, 'EXPIRED'::text]))),
    CONSTRAINT table_invites_pkey PRIMARY KEY (id),
    CONSTRAINT table_invites_from_id_fkey FOREIGN KEY (from_id) REFERENCES users(id),
    CONSTRAINT table_invites_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT table_invites_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE UNIQUE INDEX table_invites_one_pending_per_user ON table_invites USING btree (table_id, user_id) WHERE (status = 'PENDING'::text);
CREATE INDEX table_invites_recipient_status_idx ON table_invites USING btree (user_id, status);

-- table_members
CREATE TABLE table_members (
    table_id uuid NOT NULL,
    user_id uuid NOT NULL,
    role text NOT NULL,
    can_bet boolean DEFAULT true NOT NULL,
    can_text boolean DEFAULT true NOT NULL,
    can_react boolean DEFAULT true NOT NULL,
    can_send_gifs boolean DEFAULT true NOT NULL,
    joined_at timestamp with time zone DEFAULT now() NOT NULL,
    can_poll boolean DEFAULT true NOT NULL,
    host_points_limit_cents integer,
    own_points_limit_cents integer,
    CONSTRAINT hosts_have_all_permissions CHECK (((role <> 'HOST'::text) OR (can_bet AND can_text AND can_react AND can_send_gifs AND can_poll))),
    CONSTRAINT table_members_role_check CHECK ((role = ANY (ARRAY['HOST'::text, 'MEMBER'::text]))),
    CONSTRAINT table_members_host_points_limit_check CHECK (((host_points_limit_cents IS NULL) OR (host_points_limit_cents >= 0))),
    CONSTRAINT table_members_own_points_limit_check CHECK (((own_points_limit_cents IS NULL) OR (own_points_limit_cents >= 0))),
    CONSTRAINT table_members_pkey PRIMARY KEY (table_id, user_id),
    CONSTRAINT table_members_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT table_members_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX table_members_user_id_idx ON table_members USING btree (user_id);
-- One host per table (owner decision, 2026-12-13): a handover demotes the old host before promoting the new one.
CREATE UNIQUE INDEX table_members_one_host_idx ON table_members USING btree (table_id) WHERE (role = 'HOST'::text);

-- quickpick_subscriptions
CREATE TABLE quickpick_subscriptions (
    subscriber_table_id uuid NOT NULL,
    source_table_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT quickpick_subscriptions_not_self CHECK ((subscriber_table_id <> source_table_id)),
    CONSTRAINT quickpick_subscriptions_pkey PRIMARY KEY (subscriber_table_id, source_table_id),
    CONSTRAINT quickpick_subscriptions_source_table_id_fkey FOREIGN KEY (source_table_id) REFERENCES tables(id),
    CONSTRAINT quickpick_subscriptions_subscriber_table_id_fkey FOREIGN KEY (subscriber_table_id) REFERENCES tables(id)
);
CREATE INDEX quickpick_subscriptions_source_idx ON quickpick_subscriptions USING btree (source_table_id);

-- counters: fixed-window counts for rate limits (common.Counters). Disposable, so UNLOGGED:
-- no WAL, emptied after a crash, which only resets open windows. Expired rows are deleted daily.
CREATE UNLOGGED TABLE counters (
    key text NOT NULL,
    count integer NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    CONSTRAINT counters_count_check CHECK ((count >= 0)),
    CONSTRAINT counters_key_check CHECK ((btrim(key) <> ''::text)),
    CONSTRAINT counters_pkey PRIMARY KEY (key)
);
CREATE INDEX counters_expires_idx ON counters USING btree (expires_at);

-- job_leases: background jobs that must run on one instance at a time and at most once per interval across all of
-- them (common.JobLeases): the sports pollers, sweeps and cleanups.
CREATE TABLE job_leases (
    job text NOT NULL,
    leased_until timestamp with time zone NOT NULL,
    leased_by text NOT NULL,
    CONSTRAINT job_leases_job_check CHECK ((btrim(job) <> ''::text)),
    CONSTRAINT job_leases_pkey PRIMARY KEY (job)
);

-- bets
CREATE TABLE bets (
    id uuid NOT NULL,
    table_id uuid NOT NULL,
    proposer_id uuid NOT NULL,
    mode text NOT NULL,
    game_id text,
    config jsonb NOT NULL,
    question text NOT NULL,
    choices jsonb NOT NULL,
    wager_cents bigint NOT NULL,
    -- A wager of 0 is a 4fun bet: derived, so the two can never disagree.
    is_4fun boolean GENERATED ALWAYS AS ((wager_cents = 0)) STORED NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    locks_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    locked_at timestamp with time zone,
    closed_at timestamp with time zone,
    points_settled_at timestamp with time zone,
    baseline jsonb,
    includes_overtime boolean,
    settler_rule text,
    called_by uuid,
    winning_choice text,
    wash_reason text,
    version bigint DEFAULT 0 NOT NULL,
    overridden_by uuid,
    overridden_at timestamp with time zone,
    rematch_of uuid,
    CONSTRAINT bets_baseline_check CHECK (((baseline IS NULL) OR (jsonb_typeof(baseline) = 'object'::text))),
    CONSTRAINT bets_choices_check CHECK (((jsonb_typeof(choices) = 'array'::text) AND (jsonb_array_length(choices) >= 2))),
    CONSTRAINT bets_config_check CHECK ((jsonb_typeof(config) = 'object'::text)),
    CONSTRAINT bets_game_required CHECK (((mode = ANY (ARRAY['u2pick'::text, 'jackblack'::text, 'holdem'::text])) OR (game_id IS NOT NULL))),
    CONSTRAINT bets_locked CHECK ((((status = 'ACTIVE'::text) AND (locked_at IS NULL)) OR ((status <> 'ACTIVE'::text) AND (locked_at IS NOT NULL)))),
    CONSTRAINT bets_mode_check CHECK ((mode = ANY (ARRAY['u2pick'::text, 'spreads'::text, 'totals'::text, 'player_props'::text, 'king_of_the_hill'::text, 'next_score'::text, 'predict_drive'::text, 'jackblack'::text, 'holdem'::text]))),
    CONSTRAINT bets_override_audit CHECK (((overridden_by IS NULL) = (overridden_at IS NULL))),
    CONSTRAINT bets_question_check CHECK ((btrim(question) <> ''::text)),
    CONSTRAINT bets_settler_rule_check CHECK ((settler_rule = ANY (ARRAY['anyone'::text, 'non_participants'::text, 'hosts'::text, 'me'::text]))),
    CONSTRAINT bets_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'PENDING'::text, 'SETTLED'::text, 'WASHED'::text]))),
    CONSTRAINT bets_unresolved_points CHECK (((points_settled_at IS NULL) OR (status = ANY (ARRAY['SETTLED'::text, 'WASHED'::text])))),
    CONSTRAINT bets_version_check CHECK ((version >= 0)),
    CONSTRAINT bets_wager_cents_check CHECK ((wager_cents >= 0)),
    CONSTRAINT bets_wager_range CHECK (((wager_cents = 0) OR ((wager_cents >= 10) AND (wager_cents <= 1000)))),
    CONSTRAINT bets_id_table_unique UNIQUE (id, table_id),
    CONSTRAINT bets_ledger_reference_unique UNIQUE (id, table_id, is_4fun),
    CONSTRAINT bets_pkey PRIMARY KEY (id),
    CONSTRAINT bets_called_by_fkey FOREIGN KEY (called_by) REFERENCES users(id),
    CONSTRAINT bets_overridden_by_fkey FOREIGN KEY (overridden_by) REFERENCES users(id),
    CONSTRAINT bets_proposer_id_fkey FOREIGN KEY (proposer_id) REFERENCES users(id),
    CONSTRAINT bets_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT bets_rematch_of_fkey FOREIGN KEY (rematch_of) REFERENCES bets(id)
);
CREATE INDEX bets_due_to_lock_idx ON bets USING btree (locks_at, id) WHERE (status = 'ACTIVE'::text);
CREATE INDEX bets_proposer_idx ON bets USING btree (proposer_id, created_at DESC, id DESC);
-- Bet lists page per table, newest first (BetReadController, docs/site/adr/0007-home-feed-reads.md): each table's
-- page is one index range, with or without a status.
CREATE INDEX bets_table_created_idx ON bets USING btree (table_id, created_at DESC, id DESC);
CREATE INDEX bets_table_status_created_idx ON bets USING btree (table_id, status, created_at DESC, id DESC);
-- Sports resolution and the U2Pick time limit look only at Pending bets, a small slice of all bets.
CREATE INDEX bets_pending_idx ON bets USING btree (mode, locked_at, id) WHERE (status = 'PENDING'::text);
-- A game's data changed: resolve the Pending bets on that game.
CREATE INDEX bets_pending_game_idx ON bets USING btree (game_id) WHERE (status = 'PENDING'::text);
-- Resolved bets whose points a host hasn't settled yet: the live list's newest few and the Settle panel's count.
CREATE INDEX bets_awaiting_points_idx ON bets USING btree (table_id, closed_at DESC, id DESC)
    WHERE ((status = 'SETTLED'::text) AND (NOT is_4fun) AND (points_settled_at IS NULL));
-- "Run it back": a finished card game has at most one rematch.
CREATE UNIQUE INDEX bets_one_rematch ON bets USING btree (rematch_of) WHERE (rematch_of IS NOT NULL);

-- bet_participants
CREATE TABLE bet_participants (
    bet_id uuid NOT NULL,
    user_id uuid NOT NULL,
    participation_order bigint GENERATED ALWAYS AS IDENTITY,
    joined_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT bet_participants_participation_order_key UNIQUE (participation_order),
    CONSTRAINT bet_participants_pkey PRIMARY KEY (bet_id, user_id),
    CONSTRAINT bet_participants_bet_id_fkey FOREIGN KEY (bet_id) REFERENCES bets(id),
    CONSTRAINT bet_participants_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);

-- picks
CREATE TABLE picks (
    bet_id uuid NOT NULL,
    user_id uuid NOT NULL,
    choice text NOT NULL,
    picked_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT picks_choice_check CHECK (((btrim(choice) <> ''::text) AND (lower(btrim(choice)) <> 'no guess'::text))),
    CONSTRAINT picks_pkey PRIMARY KEY (bet_id, user_id),
    CONSTRAINT picks_bet_id_user_id_fkey FOREIGN KEY (bet_id, user_id) REFERENCES bet_participants(bet_id, user_id)
);
CREATE INDEX picks_user_idx ON picks USING btree (user_id);

-- ledger_entries
CREATE TABLE ledger_entries (
    id uuid NOT NULL,
    table_id uuid NOT NULL,
    bet_id uuid NOT NULL,
    user_id uuid NOT NULL,
    delta_cents bigint NOT NULL,
    is_4fun boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ledger_entries_delta_cents_check CHECK ((delta_cents <> 0)),
    CONSTRAINT ledger_entries_is_4fun_check CHECK ((NOT is_4fun)),
    CONSTRAINT ledger_entries_pkey PRIMARY KEY (id),
    CONSTRAINT ledger_entries_bet_id_table_id_is_4fun_fkey FOREIGN KEY (bet_id, table_id, is_4fun) REFERENCES bets(id, table_id, is_4fun),
    CONSTRAINT ledger_entries_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX ledger_entries_bet_idx ON ledger_entries USING btree (bet_id);
CREATE INDEX ledger_entries_user_table_idx ON ledger_entries USING btree (user_id, table_id);
CREATE TRIGGER ledger_entries_append_only BEFORE DELETE OR UPDATE OR TRUNCATE ON ledger_entries FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_mutation();
CREATE TRIGGER ledger_entries_lock_bet BEFORE INSERT ON ledger_entries FOR EACH ROW EXECUTE FUNCTION lock_ledger_bet();
CREATE CONSTRAINT TRIGGER ledger_entries_zero_sum AFTER INSERT ON ledger_entries DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_ledger_zero_sum();

-- settlements
CREATE TABLE settlements (
    id uuid NOT NULL,
    table_id uuid NOT NULL,
    host_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT settlements_id_table_id_host_id_key UNIQUE (id, table_id, host_id),
    CONSTRAINT settlements_id_table_id_key UNIQUE (id, table_id),
    CONSTRAINT settlements_pkey PRIMARY KEY (id),
    CONSTRAINT settlements_host_id_fkey FOREIGN KEY (host_id) REFERENCES users(id),
    CONSTRAINT settlements_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id)
);
CREATE TRIGGER settlements_immutable BEFORE DELETE OR UPDATE OR TRUNCATE ON settlements FOR EACH STATEMENT EXECUTE FUNCTION reject_settlement_history_mutation();

-- settlement_bets
CREATE TABLE settlement_bets (
    bet_id uuid NOT NULL,
    table_id uuid NOT NULL,
    settlement_id uuid NOT NULL,
    CONSTRAINT settlement_bets_pkey PRIMARY KEY (bet_id),
    CONSTRAINT settlement_bets_bet_id_table_id_fkey FOREIGN KEY (bet_id, table_id) REFERENCES bets(id, table_id),
    CONSTRAINT settlement_bets_settlement_id_table_id_fkey FOREIGN KEY (settlement_id, table_id) REFERENCES settlements(id, table_id)
);
CREATE INDEX settlements_host_idx ON settlements USING btree (host_id);
CREATE INDEX settlement_bets_settlement_idx ON settlement_bets USING btree (settlement_id);
CREATE TRIGGER settlement_bets_immutable BEFORE DELETE OR UPDATE OR TRUNCATE ON settlement_bets FOR EACH STATEMENT EXECUTE FUNCTION reject_settlement_history_mutation();

-- settles
CREATE TABLE settles (
    id uuid NOT NULL,
    sender_id uuid NOT NULL,
    other_id uuid NOT NULL,
    kind text NOT NULL,
    payer_id uuid,
    payee_id uuid,
    amount_cents bigint NOT NULL,
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    reject_by timestamp with time zone,
    rejected_at timestamp with time zone,
    note text,
    reject_note text,
    accepted_at timestamp with time zone,
    CONSTRAINT settles_amount_cents_check CHECK ((amount_cents >= 0)),
    CONSTRAINT settles_note_length_check CHECK (((note IS NULL) OR ((char_length(note) >= 1) AND (char_length(note) <= 300)))),
    CONSTRAINT settles_reject_note_length_check CHECK (((reject_note IS NULL) OR ((char_length(reject_note) >= 1) AND (char_length(reject_note) <= 300)))),
    CONSTRAINT settles_reject_note_only_rejected_check CHECK (((reject_note IS NULL) OR (rejected_at IS NOT NULL))),
    CONSTRAINT settles_distinct_parties CHECK ((sender_id <> other_id)),
    CONSTRAINT settles_kind_check CHECK ((kind = ANY (ARRAY['sent'::text, 'received'::text]))),
    CONSTRAINT settles_net_parties CHECK ((((amount_cents = 0) AND (payer_id IS NULL) AND (payee_id IS NULL)) OR ((amount_cents > 0) AND (payer_id IS NOT NULL) AND (payee_id IS NOT NULL) AND (payer_id <> payee_id) AND ((payer_id = sender_id) OR (payer_id = other_id)) AND ((payee_id = sender_id) OR (payee_id = other_id))))),
    CONSTRAINT settles_reject_only_sent CHECK (((rejected_at IS NULL) OR (kind = 'sent'::text))),
    CONSTRAINT settles_accept_only_sent CHECK (((accepted_at IS NULL) OR (kind = 'sent'::text))),
    CONSTRAINT settles_accept_or_reject_check CHECK (((accepted_at IS NULL) OR (rejected_at IS NULL))),
    CONSTRAINT settles_window_only_when_sent CHECK (((kind = 'sent'::text) = (reject_by IS NOT NULL))),
    CONSTRAINT settles_pkey PRIMARY KEY (id),
    CONSTRAINT settles_other_id_fkey FOREIGN KEY (other_id) REFERENCES users(id),
    CONSTRAINT settles_payee_id_fkey FOREIGN KEY (payee_id) REFERENCES users(id),
    CONSTRAINT settles_payer_id_fkey FOREIGN KEY (payer_id) REFERENCES users(id),
    CONSTRAINT settles_sender_id_fkey FOREIGN KEY (sender_id) REFERENCES users(id)
);
CREATE INDEX settles_pair_idx ON settles USING btree (LEAST(sender_id, other_id), GREATEST(sender_id, other_id), created_at DESC, id DESC);
CREATE TRIGGER settles_protected BEFORE DELETE OR UPDATE ON settles FOR EACH ROW EXECUTE FUNCTION protect_settle();

-- settlement_lines
CREATE TABLE settlement_lines (
    id uuid NOT NULL,
    settlement_id uuid NOT NULL,
    table_id uuid NOT NULL,
    host_id uuid NOT NULL,
    payer_id uuid NOT NULL,
    payee_id uuid NOT NULL,
    amount_cents bigint NOT NULL,
    status text DEFAULT 'unpaid'::text NOT NULL,
    revision integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    settle_id uuid,
    CONSTRAINT settlement_lines_amount_cents_check CHECK ((amount_cents > 0)),
    CONSTRAINT settlement_lines_closed_by_settle CHECK (((status = 'unpaid'::text) = (settle_id IS NULL))),
    CONSTRAINT settlement_lines_distinct_parties CHECK ((payer_id <> payee_id)),
    CONSTRAINT settlement_lines_include_host CHECK (((payer_id = host_id) OR (payee_id = host_id))),
    CONSTRAINT settlement_lines_revision_check CHECK ((revision >= 0)),
    CONSTRAINT settlement_lines_status_check CHECK ((status = ANY (ARRAY['unpaid'::text, 'paid'::text]))),
    CONSTRAINT settlement_lines_pkey PRIMARY KEY (id),
    CONSTRAINT settlement_lines_payee_id_fkey FOREIGN KEY (payee_id) REFERENCES users(id),
    CONSTRAINT settlement_lines_payer_id_fkey FOREIGN KEY (payer_id) REFERENCES users(id),
    CONSTRAINT settlement_lines_settle_id_fkey FOREIGN KEY (settle_id) REFERENCES settles(id),
    CONSTRAINT settlement_lines_settlement_id_table_id_host_id_fkey FOREIGN KEY (settlement_id, table_id, host_id) REFERENCES settlements(id, table_id, host_id)
);
CREATE UNIQUE INDEX settlement_lines_one_per_counterparty ON settlement_lines USING btree (settlement_id, (
CASE
    WHEN (payer_id = host_id) THEN payee_id
    ELSE payer_id
END));
-- Undoing or rejecting a Settle finds its lines (SettleService).
CREATE INDEX settlement_lines_settle_idx ON settlement_lines USING btree (settle_id) WHERE (settle_id IS NOT NULL);
CREATE INDEX settlement_lines_payee_idx ON settlement_lines USING btree (payee_id, status);
CREATE INDEX settlement_lines_payer_idx ON settlement_lines USING btree (payer_id, status);
CREATE INDEX settlement_lines_table_idx ON settlement_lines USING btree (table_id, status);
CREATE TRIGGER settlement_lines_identity_immutable BEFORE UPDATE ON settlement_lines FOR EACH ROW EXECUTE FUNCTION protect_settlement_line_identity();
CREATE TRIGGER settlement_lines_no_removal BEFORE DELETE OR TRUNCATE ON settlement_lines FOR EACH STATEMENT EXECUTE FUNCTION reject_settlement_history_mutation();

-- chat_messages
CREATE TABLE chat_messages (
    id uuid NOT NULL,
    table_id uuid NOT NULL,
    message_order bigint NOT NULL,
    kind text NOT NULL,
    author_id uuid,
    text text,
    gif_id text,
    bet_id uuid,
    settlement_id uuid,
    created_at timestamp with time zone NOT NULL,
    system_event text,
    system_subject_id uuid,
    poll_options text[],
    CONSTRAINT chat_message_shape CHECK ((((kind = 'text'::text) AND (author_id IS NOT NULL) AND (text IS NOT NULL) AND (btrim(text) <> ''::text) AND (gif_id IS NULL) AND (bet_id IS NULL) AND (settlement_id IS NULL) AND (poll_options IS NULL)) OR ((kind = 'gif'::text) AND (author_id IS NOT NULL) AND (gif_id IS NOT NULL) AND (btrim(gif_id) <> ''::text) AND (text IS NULL) AND (bet_id IS NULL) AND (settlement_id IS NULL) AND (poll_options IS NULL)) OR ((kind = 'bet'::text) AND (author_id IS NOT NULL) AND (bet_id IS NOT NULL) AND (text IS NULL) AND (gif_id IS NULL) AND (settlement_id IS NULL) AND (poll_options IS NULL)) OR ((kind = 'system'::text) AND (author_id IS NULL) AND (text IS NOT NULL) AND (btrim(text) <> ''::text) AND (gif_id IS NULL) AND (bet_id IS NULL) AND (settlement_id IS NULL) AND (poll_options IS NULL)) OR ((kind = 'settlement'::text) AND (author_id IS NULL) AND (settlement_id IS NOT NULL) AND (text IS NULL) AND (gif_id IS NULL) AND (bet_id IS NULL) AND (poll_options IS NULL)) OR ((kind = 'poll'::text) AND (author_id IS NOT NULL) AND (text IS NOT NULL) AND (btrim(text) <> ''::text) AND (poll_options IS NOT NULL) AND ((cardinality(poll_options) >= 2) AND (cardinality(poll_options) <= 6)) AND (array_position(poll_options, NULL::text) IS NULL) AND (gif_id IS NULL) AND (bet_id IS NULL) AND (settlement_id IS NULL)))),
    CONSTRAINT chat_messages_kind_check CHECK ((kind = ANY (ARRAY['text'::text, 'gif'::text, 'bet'::text, 'system'::text, 'settlement'::text, 'poll'::text]))),
    CONSTRAINT chat_system_attribution_shape CHECK ((((system_event IS NULL) AND (system_subject_id IS NULL)) OR ((kind = 'system'::text) AND (system_event IS NOT NULL) AND (system_subject_id IS NOT NULL) AND (((system_event = 'host_changed'::text) AND (text = 'A member is now the host'::text)) OR ((system_event = 'member_left'::text) AND (text = 'A member left'::text)) OR ((system_event = 'bet_override'::text) AND (text ~~ 'A host %'::text)))))),
    CONSTRAINT chat_messages_message_order_key UNIQUE (message_order),
    CONSTRAINT chat_messages_pkey PRIMARY KEY (id),
    CONSTRAINT chat_messages_author_id_fkey FOREIGN KEY (author_id) REFERENCES users(id),
    CONSTRAINT chat_messages_bet_id_table_id_fkey FOREIGN KEY (bet_id, table_id) REFERENCES bets(id, table_id),
    CONSTRAINT chat_messages_settlement_id_table_id_fkey FOREIGN KEY (settlement_id, table_id) REFERENCES settlements(id, table_id),
    CONSTRAINT chat_messages_system_subject_id_fkey FOREIGN KEY (system_subject_id) REFERENCES users(id),
    CONSTRAINT chat_messages_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id)
);
ALTER SEQUENCE chat_message_order_seq OWNED BY chat_messages.message_order;
CREATE INDEX chat_messages_author_idx ON chat_messages USING btree (author_id, created_at DESC, id DESC) WHERE (author_id IS NOT NULL);
CREATE UNIQUE INDEX chat_messages_one_per_settlement ON chat_messages USING btree (settlement_id) WHERE (settlement_id IS NOT NULL);
CREATE INDEX chat_messages_table_order_idx ON chat_messages USING btree (table_id, message_order);
CREATE INDEX chat_messages_system_subject_idx ON chat_messages USING btree (system_subject_id) WHERE (system_subject_id IS NOT NULL);
CREATE TRIGGER chat_messages_assign_position BEFORE INSERT ON chat_messages FOR EACH ROW EXECUTE FUNCTION assign_chat_message_position();
CREATE TRIGGER chat_messages_position_immutable BEFORE UPDATE ON chat_messages FOR EACH ROW EXECUTE FUNCTION protect_chat_message_position();

-- chat_read_positions
CREATE TABLE chat_read_positions (
    table_id uuid NOT NULL,
    user_id uuid NOT NULL,
    last_read_order bigint NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT chat_read_positions_last_read_order_check CHECK ((last_read_order > 0)),
    CONSTRAINT chat_read_positions_pkey PRIMARY KEY (table_id, user_id),
    CONSTRAINT chat_read_positions_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT chat_read_positions_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX chat_read_positions_user_idx ON chat_read_positions USING btree (user_id);

-- reactions
CREATE TABLE reactions (
    message_id uuid NOT NULL,
    user_id uuid NOT NULL,
    emoji text NOT NULL,
    CONSTRAINT reactions_emoji_check CHECK ((btrim(emoji) <> ''::text)),
    CONSTRAINT reactions_pkey PRIMARY KEY (message_id, user_id),
    CONSTRAINT reactions_message_id_fkey FOREIGN KEY (message_id) REFERENCES chat_messages(id) ON DELETE CASCADE,
    CONSTRAINT reactions_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX reactions_user_idx ON reactions USING btree (user_id);

-- feedback
CREATE TABLE feedback (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    kind text NOT NULL,
    text text NOT NULL,
    link text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    status text DEFAULT 'NEW'::text NOT NULL,
    admin_note text,
    handled_by uuid,
    handled_at timestamp with time zone,
    CONSTRAINT feedback_admin_note_check CHECK (((admin_note IS NULL) OR (char_length(admin_note) <= 500))),
    CONSTRAINT feedback_kind_check CHECK ((kind = ANY (ARRAY['mode'::text, 'perk'::text, 'gif'::text, 'bug'::text, 'other'::text]))),
    CONSTRAINT feedback_status_check CHECK ((status = ANY (ARRAY['NEW'::text, 'DONE'::text]))),
    CONSTRAINT feedback_text_check CHECK (((char_length(btrim(text)) >= 5) AND (char_length(btrim(text)) <= 1000))),
    CONSTRAINT feedback_link_check CHECK (((link IS NULL) OR ((((lower("left"(link, 7)) = 'http://'::text) AND (char_length(link) > 7)) OR ((lower("left"(link, 8)) = 'https://'::text) AND (char_length(link) > 8))) AND (translate(link, (((((chr(9) || chr(10)) || chr(11)) || chr(12)) || chr(13)) || '                  　﻿'::text), ''::text) = link)))),
    CONSTRAINT feedback_pkey PRIMARY KEY (id),
    CONSTRAINT feedback_handled_by_fkey FOREIGN KEY (handled_by) REFERENCES users(id),
    CONSTRAINT feedback_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX feedback_created_at_idx ON feedback USING btree (created_at DESC, id DESC);
CREATE INDEX feedback_user_idx ON feedback USING btree (user_id);

-- admin_user_flags
CREATE TABLE admin_user_flags (
    user_id uuid NOT NULL,
    flagged boolean DEFAULT false NOT NULL,
    strike_count smallint DEFAULT 0 NOT NULL,
    CONSTRAINT admin_user_flags_strike_count_check CHECK (((strike_count >= 0) AND (strike_count <= 3))),
    CONSTRAINT admin_user_flags_pkey PRIMARY KEY (user_id),
    CONSTRAINT admin_user_flags_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);

-- table_archive_members
CREATE TABLE table_archive_members (
    table_id uuid NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT table_archive_members_pkey PRIMARY KEY (table_id, user_id),
    CONSTRAINT table_archive_members_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT table_archive_members_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX table_archive_members_user_idx ON table_archive_members USING btree (user_id);

-- http_idempotency
CREATE TABLE http_idempotency (
    user_id uuid NOT NULL,
    key_digest bytea NOT NULL,
    request_digest bytea NOT NULL,
    operation text NOT NULL,
    response_status smallint NOT NULL,
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    response_resource_id uuid,
    response_data jsonb,
    CONSTRAINT http_idempotency_key_digest_check CHECK ((octet_length(key_digest) = 32)),
    CONSTRAINT http_idempotency_operation_check CHECK ((btrim(operation) <> ''::text)),
    CONSTRAINT http_idempotency_request_digest_check CHECK ((octet_length(request_digest) = 32)),
    CONSTRAINT http_idempotency_response_data_array CHECK (((response_data IS NULL) OR (jsonb_typeof(response_data) = 'array'::text))),
    CONSTRAINT http_idempotency_response_status_check CHECK ((response_status = ANY (ARRAY[200, 201, 204]))),
    CONSTRAINT http_idempotency_pkey PRIMARY KEY (user_id, key_digest),
    CONSTRAINT http_idempotency_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
-- Old retry records are deleted by age (common.IdempotencyCleanup).
CREATE INDEX http_idempotency_created_idx ON http_idempotency USING btree (created_at);

-- http_idempotency_key_guard
CREATE TABLE http_idempotency_key_guard (
    singleton boolean DEFAULT true NOT NULL,
    key_verifier bytea NOT NULL,
    CONSTRAINT http_idempotency_key_guard_key_verifier_check CHECK ((octet_length(key_verifier) = 32)),
    CONSTRAINT http_idempotency_key_guard_singleton_check CHECK (singleton),
    CONSTRAINT http_idempotency_key_guard_pkey PRIMARY KEY (singleton)
);

-- invite_preferences
CREATE TABLE invite_preferences (
    user_id uuid NOT NULL,
    friends text DEFAULT 'open'::text NOT NULL,
    following text DEFAULT 'request'::text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT invite_preferences_following_check CHECK ((following = ANY (ARRAY['open'::text, 'request'::text, 'closed'::text]))),
    CONSTRAINT invite_preferences_friends_check CHECK ((friends = ANY (ARRAY['open'::text, 'request'::text, 'closed'::text]))),
    CONSTRAINT invite_preferences_pkey PRIMARY KEY (user_id),
    CONSTRAINT invite_preferences_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);

-- settlement_pair_reviews
CREATE TABLE settlement_pair_reviews (
    user_id uuid NOT NULL,
    other_user_id uuid NOT NULL,
    revision uuid NOT NULL,
    reviewed_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT settlement_pair_reviews_check CHECK ((user_id <> other_user_id)),
    CONSTRAINT settlement_pair_reviews_pkey PRIMARY KEY (user_id, other_user_id),
    CONSTRAINT settlement_pair_reviews_other_user_id_fkey FOREIGN KEY (other_user_id) REFERENCES users(id),
    CONSTRAINT settlement_pair_reviews_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);

-- games
CREATE TABLE games (
    id text NOT NULL,
    league text NOT NULL,
    provider_id text NOT NULL,
    status text NOT NULL,
    starts_at timestamp with time zone NOT NULL,
    period integer,
    clock text,
    home_abbreviation text NOT NULL,
    home_name text NOT NULL,
    home_city text NOT NULL,
    home_score integer,
    away_abbreviation text NOT NULL,
    away_name text NOT NULL,
    away_city text NOT NULL,
    away_score integer,
    observed_at timestamp with time zone NOT NULL,
    provider_state text,
    home_periods integer[] DEFAULT '{}'::integer[] NOT NULL,
    away_periods integer[] DEFAULT '{}'::integer[] NOT NULL,
    final_at timestamp with time zone,
    stats_fetched_at timestamp with time zone,
    plays_fetched_at timestamp with time zone,
    lines_fetched_at timestamp with time zone,
    props_fetched_at timestamp with time zone,
    CONSTRAINT games_away_abbreviation_check CHECK ((btrim(away_abbreviation) <> ''::text)),
    CONSTRAINT games_away_score_check CHECK (((away_score IS NULL) OR (away_score >= 0))),
    CONSTRAINT games_final_at CHECK (((final_at IS NULL) OR (status = 'FINAL'::text))),
    CONSTRAINT games_home_abbreviation_check CHECK ((btrim(home_abbreviation) <> ''::text)),
    CONSTRAINT games_home_score_check CHECK (((home_score IS NULL) OR (home_score >= 0))),
    CONSTRAINT games_id_check CHECK ((id ~ '^(NBA|NFL)-[A-Za-z0-9_-]+$'::text)),
    CONSTRAINT games_league_check CHECK ((league = ANY (ARRAY['NBA'::text, 'NFL'::text]))),
    CONSTRAINT games_period_check CHECK (((period IS NULL) OR (period >= 1))),
    CONSTRAINT games_provider_id_check CHECK ((btrim(provider_id) <> ''::text)),
    CONSTRAINT games_status_check CHECK ((status = ANY (ARRAY['SCHEDULED'::text, 'LIVE'::text, 'FINAL'::text, 'POSTPONED'::text]))),
    CONSTRAINT games_league_provider_id_key UNIQUE (league, provider_id),
    CONSTRAINT games_pkey PRIMARY KEY (id)
);
CREATE INDEX games_live_idx ON games USING btree (starts_at) WHERE (status = 'LIVE'::text);
CREATE INDEX games_starts_at_idx ON games USING btree (starts_at);

-- sports_feed_status
CREATE TABLE sports_feed_status (
    league text NOT NULL,
    dataset text NOT NULL,
    last_run_at timestamp with time zone,
    last_success_at timestamp with time zone,
    last_failure_at timestamp with time zone,
    last_failure text,
    failures integer DEFAULT 0 NOT NULL,
    retry_at timestamp with time zone,
    cursor text,
    cycle_started_at timestamp with time zone,
    cycle_finished_at timestamp with time zone,
    CONSTRAINT sports_feed_status_dataset_check CHECK ((dataset = ANY (ARRAY['games'::text, 'stats'::text, 'players'::text, 'season_averages'::text, 'box_scores'::text, 'plays'::text, 'lines'::text, 'props'::text, 'injuries'::text, 'backfill'::text]))),
    CONSTRAINT sports_feed_status_failures_check CHECK ((failures >= 0)),
    CONSTRAINT sports_feed_status_league_check CHECK ((league = ANY (ARRAY['NBA'::text, 'NFL'::text]))),
    CONSTRAINT sports_feed_status_pkey PRIMARY KEY (league, dataset)
);

-- reports
CREATE TABLE reports (
    id uuid NOT NULL,
    reporter_id uuid NOT NULL,
    target_id uuid NOT NULL,
    reason text NOT NULL,
    note text NOT NULL,
    table_id uuid,
    message_id uuid,
    message_snapshot text,
    status text DEFAULT 'OPEN'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT reports_check CHECK (((char_length(note) <= 500) AND ((reason <> 'other'::text) OR (char_length(btrim(note)) > 0)))),
    CONSTRAINT reports_message_needs_table CHECK (((message_id IS NULL) OR (table_id IS NOT NULL))),
    CONSTRAINT reports_not_self CHECK ((reporter_id <> target_id)),
    CONSTRAINT reports_reason_check CHECK ((reason = ANY (ARRAY['harassment'::text, 'settlement'::text, 'spam'::text, 'offensive'::text, 'other'::text]))),
    CONSTRAINT reports_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'RESOLVED'::text, 'DISMISSED'::text]))),
    CONSTRAINT reports_pkey PRIMARY KEY (id),
    CONSTRAINT reports_message_id_fkey FOREIGN KEY (message_id) REFERENCES chat_messages(id) ON DELETE SET NULL,
    CONSTRAINT reports_reporter_id_fkey FOREIGN KEY (reporter_id) REFERENCES users(id),
    CONSTRAINT reports_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT reports_target_id_fkey FOREIGN KEY (target_id) REFERENCES users(id)
);
CREATE INDEX reports_created_idx ON reports USING btree (created_at DESC, id DESC);
-- The admin Users page counts each listed player's open reports.
CREATE INDEX reports_open_target_idx ON reports USING btree (target_id) WHERE (status = 'OPEN'::text);
CREATE UNIQUE INDEX reports_one_open_per_pair ON reports USING btree (reporter_id, target_id) WHERE (status = 'OPEN'::text);
CREATE INDEX reports_open_created_idx ON reports USING btree (created_at DESC) WHERE (status = 'OPEN'::text);
CREATE INDEX reports_reporter_created_idx ON reports USING btree (reporter_id, created_at DESC);

-- game_snapshots
CREATE TABLE game_snapshots (
    id bigint GENERATED ALWAYS AS IDENTITY,
    game_id text NOT NULL,
    observed_at timestamp with time zone NOT NULL,
    status text NOT NULL,
    provider_state text,
    period integer,
    clock text,
    home_score integer,
    away_score integer,
    home_periods integer[] NOT NULL,
    away_periods integer[] NOT NULL,
    CONSTRAINT game_snapshots_away_score_check CHECK (((away_score IS NULL) OR (away_score >= 0))),
    CONSTRAINT game_snapshots_home_score_check CHECK (((home_score IS NULL) OR (home_score >= 0))),
    CONSTRAINT game_snapshots_period_check CHECK (((period IS NULL) OR (period >= 1))),
    CONSTRAINT game_snapshots_status_check CHECK ((status = ANY (ARRAY['SCHEDULED'::text, 'LIVE'::text, 'FINAL'::text, 'POSTPONED'::text]))),
    CONSTRAINT game_snapshots_pkey PRIMARY KEY (id),
    CONSTRAINT game_snapshots_game_id_fkey FOREIGN KEY (game_id) REFERENCES games(id)
);
CREATE INDEX game_snapshots_game_idx ON game_snapshots USING btree (game_id, observed_at, id);

-- game_observations: each feed fetch that saw a game while it could move (live, starting soon, or changing), by
-- kind: 'game' (the scoreboard), 'stats' (player stats) or 'plays' (play-by-play). A sports bet counts from the first fetch of each kind
-- it needs after its start, so a stalled feed can't count plays made before lock. Kept 7 days.
CREATE TABLE game_observations (
    game_id text NOT NULL,
    kind text NOT NULL,
    observed_at timestamp with time zone NOT NULL,
    status text,
    CONSTRAINT game_observations_kind_check CHECK ((kind = ANY (ARRAY['game'::text, 'stats'::text, 'plays'::text]))),
    CONSTRAINT game_observations_status_check CHECK (((kind <> 'game'::text) = (status IS NULL)) AND ((status IS NULL) OR (status = ANY (ARRAY['SCHEDULED'::text, 'LIVE'::text, 'FINAL'::text, 'POSTPONED'::text])))),
    CONSTRAINT game_observations_pkey PRIMARY KEY (game_id, kind, observed_at),
    CONSTRAINT game_observations_game_id_fkey FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE
);
CREATE INDEX game_observations_observed_idx ON game_observations USING btree (observed_at);

-- players
CREATE TABLE players (
    id text NOT NULL,
    league text NOT NULL,
    provider_id text NOT NULL,
    first_name text NOT NULL,
    last_name text NOT NULL,
    "position" text,
    team_abbreviation text,
    active boolean DEFAULT true NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    CONSTRAINT players_id_check CHECK ((id ~ '^(NBA|NFL)-[A-Za-z0-9_-]+$'::text)),
    CONSTRAINT players_league_check CHECK ((league = ANY (ARRAY['NBA'::text, 'NFL'::text]))),
    CONSTRAINT players_provider_id_check CHECK ((btrim(provider_id) <> ''::text)),
    CONSTRAINT players_league_provider_id_key UNIQUE (league, provider_id),
    CONSTRAINT players_pkey PRIMARY KEY (id)
);
CREATE INDEX players_team_idx ON players USING btree (league, team_abbreviation) WHERE active;

-- player_game_stats
CREATE TABLE player_game_stats (
    game_id text NOT NULL,
    player_id text NOT NULL,
    team_abbreviation text,
    played boolean NOT NULL,
    stats jsonb NOT NULL,
    observed_at timestamp with time zone NOT NULL,
    CONSTRAINT player_game_stats_pkey PRIMARY KEY (game_id, player_id),
    CONSTRAINT player_game_stats_game_id_fkey FOREIGN KEY (game_id) REFERENCES games(id),
    CONSTRAINT player_game_stats_player_id_fkey FOREIGN KEY (player_id) REFERENCES players(id)
);

-- player_season_averages: each player's per-game averages this season, by stat key, for the picker before kickoff.
CREATE TABLE player_season_averages (
    player_id text NOT NULL,
    season integer NOT NULL,
    games integer NOT NULL,
    averages jsonb NOT NULL,
    refreshed_at timestamp with time zone NOT NULL,
    CONSTRAINT player_season_averages_averages_check CHECK ((jsonb_typeof(averages) = 'object'::text)),
    CONSTRAINT player_season_averages_games_check CHECK ((games >= 0)),
    CONSTRAINT player_season_averages_pkey PRIMARY KEY (player_id),
    CONSTRAINT player_season_averages_player_id_fkey FOREIGN KEY (player_id) REFERENCES players(id) ON DELETE CASCADE
);

-- player_stat_snapshots
CREATE TABLE player_stat_snapshots (
    id bigint GENERATED ALWAYS AS IDENTITY,
    game_id text NOT NULL,
    player_id text NOT NULL,
    observed_at timestamp with time zone NOT NULL,
    played boolean NOT NULL,
    stats jsonb NOT NULL,
    CONSTRAINT player_stat_snapshots_pkey PRIMARY KEY (id),
    CONSTRAINT player_stat_snapshots_game_id_fkey FOREIGN KEY (game_id) REFERENCES games(id),
    CONSTRAINT player_stat_snapshots_player_id_fkey FOREIGN KEY (player_id) REFERENCES players(id)
);
CREATE INDEX player_stat_snapshots_idx ON player_stat_snapshots USING btree (game_id, player_id, observed_at, id);

-- plays: each game's play-by-play, one row per play in the order it happened (NBA: the provider's play number;
-- NFL: its growing play id). A play the provider revises is updated in place and counted in revisions.
-- participants are our player ids. Scores are the score after the play.
CREATE TABLE plays (
    game_id text NOT NULL,
    play_order bigint NOT NULL,
    provider_id text NOT NULL,
    period integer,
    clock text,
    type text,
    text text,
    scoring boolean NOT NULL,
    score_value integer,
    home_score integer,
    away_score integer,
    team_abbreviation text,
    participants text[] DEFAULT '{}'::text[] NOT NULL,
    wallclock timestamp with time zone,
    first_seen_at timestamp with time zone NOT NULL,
    last_seen_at timestamp with time zone NOT NULL,
    revisions integer DEFAULT 0 NOT NULL,
    CONSTRAINT plays_period_check CHECK (((period IS NULL) OR (period >= 1))),
    CONSTRAINT plays_text_check CHECK (((text IS NULL) OR (char_length(text) <= 1000))),
    CONSTRAINT plays_score_value_check CHECK (((score_value IS NULL) OR (score_value >= 0))),
    CONSTRAINT plays_home_score_check CHECK (((home_score IS NULL) OR (home_score >= 0))),
    CONSTRAINT plays_away_score_check CHECK (((away_score IS NULL) OR (away_score >= 0))),
    CONSTRAINT plays_revisions_check CHECK ((revisions >= 0)),
    CONSTRAINT plays_seen_check CHECK ((last_seen_at >= first_seen_at)),
    CONSTRAINT plays_pkey PRIMARY KEY (game_id, play_order),
    CONSTRAINT plays_game_id_fkey FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE
);

-- game_lines: the median line across sportsbooks per game and market, one row each time the median changes. Spread
-- is the home team's line (negative when home gives points). Sources stay anonymous: only how many there were and
-- the newest one's time (the staleness rule); no names, links, odds or prices. Prediction markets are left out.
CREATE TABLE game_lines (
    id bigint GENERATED ALWAYS AS IDENTITY,
    game_id text NOT NULL,
    market text NOT NULL,
    line numeric(7,2) NOT NULL,
    sources integer NOT NULL,
    newest_source_at timestamp with time zone,
    observed_at timestamp with time zone NOT NULL,
    CONSTRAINT game_lines_market_check CHECK ((market = ANY (ARRAY['spread'::text, 'total'::text]))),
    CONSTRAINT game_lines_total_check CHECK (((market <> 'total'::text) OR (line > (0)::numeric))),
    CONSTRAINT game_lines_sources_check CHECK ((sources >= 1)),
    CONSTRAINT game_lines_pkey PRIMARY KEY (id),
    CONSTRAINT game_lines_game_id_fkey FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE
);
CREATE INDEX game_lines_game_idx ON game_lines USING btree (game_id, market, observed_at);

-- player_prop_lines: the same median history per game, player and canonical stat (over/under lines only).
CREATE TABLE player_prop_lines (
    id bigint GENERATED ALWAYS AS IDENTITY,
    game_id text NOT NULL,
    player_id text NOT NULL,
    stat text NOT NULL,
    line numeric(7,2) NOT NULL,
    sources integer NOT NULL,
    newest_source_at timestamp with time zone,
    observed_at timestamp with time zone NOT NULL,
    CONSTRAINT player_prop_lines_stat_check CHECK ((stat ~ '^[a-z_]+$'::text)),
    CONSTRAINT player_prop_lines_line_check CHECK ((line >= (0)::numeric)),
    CONSTRAINT player_prop_lines_sources_check CHECK ((sources >= 1)),
    CONSTRAINT player_prop_lines_pkey PRIMARY KEY (id),
    CONSTRAINT player_prop_lines_game_id_fkey FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE CASCADE,
    CONSTRAINT player_prop_lines_player_id_fkey FOREIGN KEY (player_id) REFERENCES players(id) ON DELETE CASCADE
);
CREATE INDEX player_prop_lines_game_idx ON player_prop_lines USING btree (game_id, player_id, stat, observed_at);

-- player_injuries: each player's current injury report, for the player picker. No row: nothing reported.
CREATE TABLE player_injuries (
    player_id text NOT NULL,
    status text NOT NULL,
    note text,
    return_date date,
    reported_at timestamp with time zone,
    updated_at timestamp with time zone NOT NULL,
    CONSTRAINT player_injuries_status_check CHECK ((status = ANY (ARRAY['OUT'::text, 'DOUBTFUL'::text, 'QUESTIONABLE'::text, 'PROBABLE'::text]))),
    CONSTRAINT player_injuries_note_check CHECK (((note IS NULL) OR (char_length(note) <= 500))),
    CONSTRAINT player_injuries_pkey PRIMARY KEY (player_id),
    CONSTRAINT player_injuries_player_id_fkey FOREIGN KEY (player_id) REFERENCES players(id) ON DELETE CASCADE
);

-- poll_votes
CREATE TABLE poll_votes (
    message_id uuid NOT NULL,
    user_id uuid NOT NULL,
    option_index smallint NOT NULL,
    voted_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT poll_votes_option_index_check CHECK (((option_index >= 0) AND (option_index <= 5))),
    CONSTRAINT poll_votes_pkey PRIMARY KEY (message_id, user_id),
    CONSTRAINT poll_votes_message_id_fkey FOREIGN KEY (message_id) REFERENCES chat_messages(id) ON DELETE CASCADE,
    CONSTRAINT poll_votes_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX poll_votes_user_idx ON poll_votes USING btree (user_id);

-- settle_lines
CREATE TABLE settle_lines (
    settle_id uuid NOT NULL,
    line_id uuid NOT NULL,
    CONSTRAINT settle_lines_pkey PRIMARY KEY (settle_id, line_id),
    CONSTRAINT settle_lines_line_id_fkey FOREIGN KEY (line_id) REFERENCES settlement_lines(id),
    CONSTRAINT settle_lines_settle_id_fkey FOREIGN KEY (settle_id) REFERENCES settles(id)
);
CREATE INDEX settle_lines_line_idx ON settle_lines USING btree (line_id);
CREATE TRIGGER settle_lines_immutable BEFORE DELETE OR UPDATE OR TRUNCATE ON settle_lines FOR EACH STATEMENT EXECUTE FUNCTION reject_settlement_history_mutation();

-- bet_box_entries: every typed bet and what came of it (the bet entry log), kept 90 days (BetBoxRetention).
-- The message has email addresses replaced; admins see no names.
CREATE TABLE bet_box_entries (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    table_id uuid NOT NULL,
    message text NOT NULL,
    hints jsonb DEFAULT '{}'::jsonb NOT NULL,
    landing text NOT NULL,
    mode text,
    result jsonb NOT NULL,
    next_step text,
    next_step_at timestamp with time zone,
    verdict text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT bet_box_entries_message_check CHECK ((char_length(message) <= 1000)),
    CONSTRAINT bet_box_entries_landing_check CHECK ((landing = ANY (ARRAY['preview'::text, 'setup'::text, 'custom'::text, 'refused'::text]))),
    CONSTRAINT bet_box_entries_next_step_check CHECK (((next_step IS NULL) OR (next_step = ANY (ARRAY['sent'::text, 'edited'::text, 'backed_out'::text])))),
    CONSTRAINT bet_box_entries_verdict_check CHECK (((verdict IS NULL) OR (verdict = ANY (ARRAY['good'::text, 'wrong'::text])))),
    CONSTRAINT bet_box_entries_pkey PRIMARY KEY (id),
    CONSTRAINT bet_box_entries_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT bet_box_entries_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id) ON DELETE CASCADE
);
CREATE INDEX bet_box_entries_created_idx ON bet_box_entries USING btree (created_at DESC, id DESC);
CREATE INDEX bet_box_entries_user_idx ON bet_box_entries USING btree (user_id);

-- admin_audit_log
CREATE TABLE admin_audit_log (
    id uuid NOT NULL,
    admin_id uuid NOT NULL,
    action text NOT NULL,
    subject_id uuid,
    query text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT admin_audit_log_action_check CHECK ((action = ANY (ARRAY['view_user'::text, 'search_activity'::text, 'view_activity'::text, 'delete_player'::text, 'unfreeze'::text, 'clear_strikes'::text, 'strike_report'::text, 'dismiss_report'::text, 'view_bet_box'::text, 'export_bet_box'::text]))),
    -- Reading the bet entry log concerns many players at once, so it names none.
    CONSTRAINT admin_audit_log_subject_check CHECK (((subject_id IS NOT NULL) OR (action = ANY (ARRAY['view_bet_box'::text, 'export_bet_box'::text])))),
    CONSTRAINT admin_audit_log_query_check CHECK (((query IS NULL) OR (char_length(query) <= 200))),
    CONSTRAINT admin_audit_log_pkey PRIMARY KEY (id),
    CONSTRAINT admin_audit_log_admin_id_fkey FOREIGN KEY (admin_id) REFERENCES users(id),
    CONSTRAINT admin_audit_log_subject_id_fkey FOREIGN KEY (subject_id) REFERENCES users(id)
);
CREATE INDEX admin_audit_log_created_idx ON admin_audit_log USING btree (created_at DESC, id DESC);
CREATE INDEX admin_audit_log_subject_idx ON admin_audit_log USING btree (subject_id, created_at DESC);

-- perf_minutes: request timings for the admin Perf tab. UNLOGGED (no write-ahead log): monitoring data, rewritten
-- every minute, that a crash may lose (PostgreSQL empties it on crash recovery).
CREATE UNLOGGED TABLE perf_minutes (
    minute timestamp with time zone NOT NULL,
    source text NOT NULL,
    method text NOT NULL,
    route text NOT NULL,
    requests integer NOT NULL,
    server_errors integer NOT NULL,
    client_errors integer NOT NULL,
    rate_limited integer NOT NULL,
    total_ms bigint NOT NULL,
    max_ms integer NOT NULL,
    buckets integer[] NOT NULL,
    CONSTRAINT perf_minutes_check CHECK (((server_errors >= 0) AND (server_errors <= requests))),
    CONSTRAINT perf_minutes_check1 CHECK (((client_errors >= 0) AND (client_errors <= requests))),
    CONSTRAINT perf_minutes_check2 CHECK (((rate_limited >= 0) AND (rate_limited <= requests))),
    CONSTRAINT perf_minutes_max_ms_check CHECK ((max_ms >= 0)),
    CONSTRAINT perf_minutes_method_check CHECK (((char_length(method) >= 1) AND (char_length(method) <= 10))),
    CONSTRAINT perf_minutes_minute_check CHECK ((date_trunc('minute'::text, minute) = minute)),
    CONSTRAINT perf_minutes_requests_check CHECK ((requests > 0)),
    CONSTRAINT perf_minutes_route_check CHECK (((char_length(route) >= 1) AND (char_length(route) <= 200))),
    CONSTRAINT perf_minutes_source_check CHECK ((source = ANY (ARRAY['server'::text, 'client'::text]))),
    CONSTRAINT perf_minutes_total_ms_check CHECK ((total_ms >= 0)),
    CONSTRAINT perf_minutes_pkey PRIMARY KEY (minute, source, method, route)
);

-- card_games
CREATE TABLE card_games (
    bet_id uuid NOT NULL,
    state jsonb NOT NULL,
    next_deadline timestamp with time zone,
    CONSTRAINT card_games_state_check CHECK ((jsonb_typeof(state) = 'object'::text)),
    CONSTRAINT card_games_pkey PRIMARY KEY (bet_id),
    CONSTRAINT card_games_bet_id_fkey FOREIGN KEY (bet_id) REFERENCES bets(id)
);
CREATE INDEX card_games_due_idx ON card_games USING btree (next_deadline) WHERE (next_deadline IS NOT NULL);

-- card_players
CREATE TABLE card_players (
    bet_id uuid NOT NULL,
    user_id uuid NOT NULL,
    risk_cents bigint NOT NULL,
    joined_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT card_players_risk_cents_check CHECK ((risk_cents >= 0)),
    CONSTRAINT card_players_pkey PRIMARY KEY (bet_id, user_id),
    CONSTRAINT card_players_bet_id_user_id_fkey FOREIGN KEY (bet_id, user_id) REFERENCES bet_participants(bet_id, user_id)
);

-- gif_favorites
CREATE TABLE gif_favorites (
    user_id uuid NOT NULL,
    gif_id text NOT NULL,
    starred_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT gif_favorites_gif_id_check CHECK ((gif_id ~ '^[a-z0-9_-]{1,40}$'::text)),
    CONSTRAINT gif_favorites_pkey PRIMARY KEY (user_id, gif_id),
    CONSTRAINT gif_favorites_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);

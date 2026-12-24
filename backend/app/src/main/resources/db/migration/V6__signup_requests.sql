-- beta.13 (owner decision, 2026-12-23): joining needs the admin's approval. A Google account with no P2Picks account
-- picks a username and accepts the Terms, which files a request here instead of creating the account; an admin
-- approves it (the account is created) or declines it (the row is deleted). One request per Google account; a request
-- is deleted once decided or 30 days old, so the email of someone who never joined isn't kept. Admins skip this.
CREATE TABLE signup_requests (
    id uuid NOT NULL,
    google_sub text NOT NULL,
    email citext,
    username citext NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT signup_requests_pkey PRIMARY KEY (id),
    CONSTRAINT signup_requests_google_sub_key UNIQUE (google_sub),
    CONSTRAINT signup_requests_username_key UNIQUE (username),
    CONSTRAINT signup_requests_username_check CHECK (((username)::text ~ '^[a-z0-9_]{3,15}$'::text)),
    CONSTRAINT signup_requests_email_check CHECK (((email IS NULL) OR (char_length((email)::text) <= 254)))
);
CREATE INDEX signup_requests_created_idx ON signup_requests USING btree (created_at DESC, id DESC);

-- Reading the list (it shows emails), approving and declining are audited. An approval's subject is the new account;
-- a page read and a decline have no subject, and a decline keeps no detail: nothing about someone who never joined.
ALTER TABLE admin_audit_log DROP CONSTRAINT admin_audit_log_action_check;
ALTER TABLE admin_audit_log ADD CONSTRAINT admin_audit_log_action_check CHECK ((action = ANY (ARRAY['view_user'::text,
    'search_activity'::text, 'view_activity'::text, 'delete_player'::text, 'unfreeze'::text, 'clear_strikes'::text,
    'strike_report'::text, 'dismiss_report'::text, 'view_bet_box'::text, 'export_bet_box'::text,
    'view_signup_requests'::text, 'approve_signup'::text, 'decline_signup'::text])));
ALTER TABLE admin_audit_log DROP CONSTRAINT admin_audit_log_subject_check;
ALTER TABLE admin_audit_log ADD CONSTRAINT admin_audit_log_subject_check CHECK (((subject_id IS NOT NULL)
    OR (action = ANY (ARRAY['view_bet_box'::text, 'export_bet_box'::text, 'view_signup_requests'::text,
        'decline_signup'::text]))));

-- Share links (owner decision, 2026-12-25): a link you copy and send, for one person. With a table it lets one person
-- join that table (only its host can make one); without, whoever accepts it and its maker follow each other. A link
-- works once and for 7 days. Only the SHA-256 of its token is stored, so the table can't be used to open links.
-- Rows are deleted once 7 days old, used or not, and with the account of either person.
CREATE TABLE share_links (
    id uuid NOT NULL,
    token_digest bytea NOT NULL,
    from_id uuid NOT NULL,
    table_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    used_by uuid,
    CONSTRAINT share_links_pkey PRIMARY KEY (id),
    CONSTRAINT share_links_token_digest_key UNIQUE (token_digest),
    CONSTRAINT share_links_token_digest_check CHECK ((octet_length(token_digest) = 32)),
    CONSTRAINT share_links_not_self CHECK ((from_id <> used_by)),
    CONSTRAINT share_links_from_id_fkey FOREIGN KEY (from_id) REFERENCES users(id),
    CONSTRAINT share_links_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT share_links_used_by_fkey FOREIGN KEY (used_by) REFERENCES users(id)
);
CREATE INDEX share_links_from_idx ON share_links USING btree (from_id);
CREATE INDEX share_links_used_by_idx ON share_links USING btree (used_by) WHERE (used_by IS NOT NULL);
CREATE INDEX share_links_created_idx ON share_links USING btree (created_at);

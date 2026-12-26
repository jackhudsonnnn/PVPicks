-- beta.15 (owner decision, 2026-12-26): someone who signs up from a friend or table link waits for the admin while the
-- link's 7 days run out. The request remembers the link they opened: its row is kept while the request waits, and
-- letting them in starts its 7 days again. Null when they came without one, or its maker's account is deleted.
ALTER TABLE signup_requests ADD COLUMN link_id uuid;
ALTER TABLE signup_requests ADD CONSTRAINT signup_requests_link_id_fkey
    FOREIGN KEY (link_id) REFERENCES share_links(id) ON DELETE SET NULL;

-- beta.12 (owner decision, 2026-12-23): a host can also add people they follow who don't follow them back, when
-- those people allow it. Their new "Hosts who follow you" setting starts closed, so nothing changes for anyone
-- until they open it. It has no Open: a host who follows you can only send a request, so someone you don't follow
-- can never put you straight into a table (owner decision, 2026-12-23, after the security review).
ALTER TABLE invite_preferences
    ADD COLUMN followers text DEFAULT 'closed'::text NOT NULL,
    ADD CONSTRAINT invite_preferences_followers_check
        CHECK ((followers = ANY (ARRAY['request'::text, 'closed'::text])));

-- How `host` may add `recipient` to a table, by the follows between them and the recipient's own settings: 'none'
-- with no follow either way, else open, request or closed (followers: request or closed). Friends (both follow) use `friends`, a recipient who
-- follows the host uses `following`, a host who follows the recipient uses `followers`. Blocks, memberships and
-- limits are checked by the callers. The one place this rule lives (table creation, adds, invitations and their
-- cleanup all read it).
CREATE FUNCTION table_invite_mode(recipient uuid, host uuid) RETURNS text
    LANGUAGE sql STABLE
    AS $$
    SELECT CASE
        WHEN NOT EXISTS (SELECT 1 FROM public.follows WHERE follower_id = recipient AND followee_id = host)
         AND NOT EXISTS (SELECT 1 FROM public.follows WHERE follower_id = host AND followee_id = recipient)
        THEN 'none'
        WHEN NOT EXISTS (SELECT 1 FROM public.follows WHERE follower_id = host AND followee_id = recipient)
        THEN COALESCE((SELECT following FROM public.invite_preferences WHERE user_id = recipient), 'request')
        WHEN NOT EXISTS (SELECT 1 FROM public.follows WHERE follower_id = recipient AND followee_id = host)
        THEN COALESCE((SELECT followers FROM public.invite_preferences WHERE user_id = recipient), 'closed')
        ELSE COALESCE((SELECT friends FROM public.invite_preferences WHERE user_id = recipient), 'open')
    END
    $$;

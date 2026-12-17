-- Dev only: a data set at the limits the app allows, for scripts/load/measure.mjs (docs/site/performance.md).
--   cap_viewer sits at 100 tables (MembershipLimits.TABLES_PER_USER).
--   "Cap 001" has 500 members (MEMBERS_PER_TABLE); the other 99 tables have 20.
--   Every table has 300 settled bets of history, 2 Active and 3 Pending U2Picks; cap_viewer is in the live ones.
-- Run against the dev database (never LAN or prod):
--   docker compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < scripts/load/seed-cap.sql
-- It does nothing if cap_viewer already exists. `docker compose down -v` removes it with the rest of dev data.
DO $seed$
DECLARE
    viewer uuid := '00000000-0000-4000-8000-00000000c000';
BEGIN
    IF EXISTS (SELECT 1 FROM users WHERE username = 'cap_viewer') THEN
        RAISE NOTICE 'cap data already seeded';
        RETURN;
    END IF;

    INSERT INTO users (id, username, hue, password_hash, role, status)
    VALUES (viewer, 'cap_viewer', 1, 'dev-seed-no-password', 'PLAYER', 'ACTIVE');
    INSERT INTO users (id, username, hue, password_hash, role, status)
    SELECT ('00000000-0000-4000-8000-' || lpad(to_hex(i), 12, '0'))::uuid, 'cap_m' || lpad(i::text, 3, '0'),
           1 + i % 5, 'dev-seed-no-password', 'PLAYER', 'ACTIVE'
    FROM generate_series(1, 499) i;

    INSERT INTO tables (id, name, emoji, quickpick_code)
    SELECT ('00000000-0000-4000-9000-' || lpad(to_hex(t), 12, '0'))::uuid, 'Cap ' || lpad(t::text, 3, '0'), 'T',
           translate(upper(substr(md5('cap-table-' || t), 1, 6)), '01', 'GH')
    FROM generate_series(1, 100) t;

    -- The viewer hosts every table; Cap 001 seats everyone, the rest 19 others each.
    INSERT INTO table_members (table_id, user_id, role)
    SELECT ('00000000-0000-4000-9000-' || lpad(to_hex(t), 12, '0'))::uuid, viewer, 'HOST'
    FROM generate_series(1, 100) t;
    INSERT INTO table_members (table_id, user_id, role)
    SELECT '00000000-0000-4000-9000-000000000001'::uuid,
           ('00000000-0000-4000-8000-' || lpad(to_hex(i), 12, '0'))::uuid, 'MEMBER'
    FROM generate_series(1, 499) i;
    INSERT INTO table_members (table_id, user_id, role)
    SELECT ('00000000-0000-4000-9000-' || lpad(to_hex(t), 12, '0'))::uuid,
           ('00000000-0000-4000-8000-' || lpad(to_hex(1 + (t * 19 + k) % 499), 12, '0'))::uuid, 'MEMBER'
    FROM generate_series(2, 100) t, generate_series(0, 18) k
    ON CONFLICT DO NOTHING;

    -- History: settled, points settled, so it no longer counts as live.
    INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents, is_4fun, status,
                      locks_at, created_at, locked_at, closed_at, points_settled_at, settler_rule, winning_choice)
    SELECT gen_random_uuid(), ('00000000-0000-4000-9000-' || lpad(to_hex(t), 12, '0'))::uuid, viewer, 'u2pick',
           '{}'::jsonb, 'Seeded question ' || n, '["Yes", "No"]'::jsonb, 100, false, 'SETTLED',
           now() - make_interval(days => n), now() - make_interval(days => n, hours => 1),
           now() - make_interval(days => n), now() - make_interval(days => n) + interval '1 hour',
           now() - make_interval(days => n) + interval '2 hours', 'anyone', 'Yes'
    FROM generate_series(1, 100) t, generate_series(1, 300) n;

    -- Live: 2 Active and 3 Pending per table, the viewer in each.
    INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents, is_4fun, status,
                      locks_at, created_at, locked_at, settler_rule)
    SELECT gen_random_uuid(), ('00000000-0000-4000-9000-' || lpad(to_hex(t), 12, '0'))::uuid, viewer, 'u2pick',
           '{}'::jsonb, 'Live question ' || n, '["Yes", "No"]'::jsonb, 100, false,
           CASE WHEN n <= 2 THEN 'ACTIVE' ELSE 'PENDING' END,
           CASE WHEN n <= 2 THEN now() + interval '7 days' ELSE now() - interval '1 hour' END,
           now() - make_interval(mins => n),
           CASE WHEN n <= 2 THEN NULL ELSE now() - interval '1 hour' END, 'anyone'
    FROM generate_series(1, 100) t, generate_series(1, 5) n;
    INSERT INTO bet_participants (bet_id, user_id)
    SELECT b.id, viewer FROM bets b
    WHERE b.proposer_id = viewer AND b.status IN ('ACTIVE', 'PENDING');

    ANALYZE users;
    ANALYZE tables;
    ANALYZE table_members;
    ANALYZE bets;
    ANALYZE bet_participants;
END
$seed$;

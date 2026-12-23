-- The operators' read-only role (docs: Production, "Operator access"). Run as the superuser on the p2picks database
-- after every deploy, since migrations can add tables:
--   P exec -T postgres psql -U postgres -d p2picks -v ON_ERROR_STOP=1 -f /docker-entrypoint-initdb.d/operator/readonly.sql
-- It lives in a subfolder so the first-start scripts beside it don't run it (the tables don't exist yet then).
--
-- p2picks_readonly logs in only over the server's local socket (no password, so never over the network), reads in
-- read-only transactions, and sees only the tables listed here: an allowlist, so a new table stays hidden until it's
-- added. Never listed: picks and card games (hidden until lock), chat and anything else players write (bet box, reports,
-- feedback, reactions, poll votes), sessions and retry keys, and users' emails and Google ids.

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'p2picks_readonly') THEN
        CREATE ROLE p2picks_readonly LOGIN;
    END IF;
END
$$;
ALTER ROLE p2picks_readonly SET default_transaction_read_only = on;
ALTER ROLE p2picks_readonly SET statement_timeout = '30s';
-- Query timings (pg_stat_statements) for the slow-query check.
GRANT pg_read_all_stats TO p2picks_readonly;
GRANT CONNECT ON DATABASE p2picks TO p2picks_readonly;
GRANT USAGE ON SCHEMA public TO p2picks_readonly;

REVOKE ALL ON ALL TABLES IN SCHEMA public FROM p2picks_readonly;
GRANT SELECT ON
    flyway_schema_history, counters, job_leases, perf_minutes, sports_feed_status,
    games, game_lines, game_observations, game_snapshots, plays, players, player_game_stats, player_injuries,
    player_prop_lines, player_season_averages, player_stat_snapshots,
    tables, table_members, table_archive_members, table_invites, table_sessions, invite_preferences, follows,
    bets, bet_participants, bet_votes, ledger_entries, member_points, standings, top_ups,
    suggestion_models, suggestion_teaching, admin_user_flags
    TO p2picks_readonly;
GRANT SELECT (id, username, hue, role, status, created_at, deleted_at, terms_accepted_at) ON users TO p2picks_readonly;

-- beta.10: each member's running points totals at a table, so points reads stop summing the whole history.
-- Ledger entries and top-ups are append-only and a standing's amounts never change (V1 triggers), so a trigger after
-- each insert keeps the totals exact for every writer. Writers already hold the table's lock and their players'
-- locks, so the totals' rows queue behind those and can't deadlock.

-- Since the member's last standing: their top-ups, and their results from the ledger. Sums of bigint cents, kept as
-- numeric like the sums they replace.
CREATE TABLE member_points (
    table_id uuid NOT NULL,
    user_id uuid NOT NULL,
    top_ups_cents numeric DEFAULT 0 NOT NULL,
    results_cents numeric DEFAULT 0 NOT NULL,
    CONSTRAINT member_points_pkey PRIMARY KEY (table_id, user_id),
    CONSTRAINT member_points_table_id_fkey FOREIGN KEY (table_id) REFERENCES tables(id),
    CONSTRAINT member_points_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id)
);

CREATE FUNCTION add_member_points() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    top_ups numeric := 0;
    results numeric := 0;
BEGIN
    IF TG_TABLE_NAME = 'ledger_entries' THEN
        results := NEW.delta_cents;
    ELSIF TG_TABLE_NAME = 'top_ups' THEN
        top_ups := NEW.amount_cents;
    ELSIF TG_TABLE_NAME = 'standings' THEN
        top_ups := -NEW.top_ups_cents;
        results := -NEW.net_cents;
    ELSE
        RAISE EXCEPTION 'add_member_points on %', TG_TABLE_NAME;
    END IF;
    INSERT INTO member_points AS p (table_id, user_id, top_ups_cents, results_cents)
    VALUES (NEW.table_id, NEW.user_id, top_ups, results)
    ON CONFLICT (table_id, user_id) DO UPDATE
        SET top_ups_cents = p.top_ups_cents + excluded.top_ups_cents,
            results_cents = p.results_cents + excluded.results_cents;
    RETURN NULL;
END;
$$;

-- Only the trigger above changes the totals: a direct UPDATE or DELETE (a hand-made data fix, an injected query) is
-- refused, like the history's own guards. TRUNCATE too (the dev reset turns user triggers off for its wipe).
CREATE FUNCTION protect_member_points() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'TRUNCATE' OR pg_trigger_depth() < 2 THEN
        RAISE EXCEPTION 'Points totals change only with their history' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER member_points_protected BEFORE UPDATE OR DELETE ON member_points
    FOR EACH ROW EXECUTE FUNCTION protect_member_points();
CREATE TRIGGER member_points_no_truncate BEFORE TRUNCATE ON member_points
    FOR EACH STATEMENT EXECUTE FUNCTION protect_member_points();

CREATE TRIGGER ledger_entries_member_points AFTER INSERT ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION add_member_points();
CREATE TRIGGER top_ups_member_points AFTER INSERT ON top_ups
    FOR EACH ROW EXECUTE FUNCTION add_member_points();
CREATE TRIGGER standings_member_points AFTER INSERT ON standings
    FOR EACH ROW EXECUTE FUNCTION add_member_points();

-- Today's totals from the history.
INSERT INTO member_points (table_id, user_id, top_ups_cents, results_cents)
SELECT table_id, user_id, sum(top_ups), sum(results) FROM (
    SELECT table_id, user_id, amount_cents::numeric AS top_ups, 0::numeric AS results FROM top_ups
    UNION ALL
    SELECT table_id, user_id, -top_ups_cents, -net_cents FROM standings
    UNION ALL
    SELECT table_id, user_id, 0, delta_cents FROM ledger_entries
) history
GROUP BY table_id, user_id;

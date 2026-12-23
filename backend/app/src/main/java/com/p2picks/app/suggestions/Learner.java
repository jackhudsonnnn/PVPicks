package com.p2picks.app.suggestions;

import com.p2picks.app.common.SuggestionRewards;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The For you learner (suggested bets Phase 4; owner, 2026-12-22): each table's own Bayesian linear model of how
 * likely a suggested bet is to be wanted, from its {@link Features}. It starts at the hand-set weights
 * ({@link HandWeights}, scaled to a send's odds) and learns only from that table's play:
 * <ul>
 *   <li>a ticket on screen at least {@link #COUNTS_MS} and not sent: reward 0;</li>
 *   <li>sent: {@link #SEND} as served, {@link #EDITED_SEND} if reworked first (the Edit button);</li>
 *   <li>each participant's thumb on the bet sent from it: {@link #THUMB} up or down;</li>
 *   <li>at lock: {@link #JOINED} times the share of the table's members who joined.</li>
 * </ul>
 * A send, thumb or lock refines the same observation (the ticket's features as served), so it adds to the reward
 * without counting the ticket twice. Before each update the model fades toward the starting weights by
 * {@link #FADE}, so roughly the last hundred events lead and a table's taste can move, but never fades below the
 * start; an idle table keeps what it learned. One account's sends and thumbs teach a table at most
 * {@link #DAILY_CAP} times a day, and its skipped tickets at most {@link #DAILY_SEEN_CAP} (counted per event in
 * {@code suggestion_teaching}; taking back what a thumb taught is free, so flips can't teach past the cap). Pages rank by a sample from the model (Thompson sampling), seeded per feed session
 * so the order holds while scrolling; the first ticket is the best mean score.
 */
@Component
class Learner implements SuggestionRewards {
    /** Hand-set scores (about 0 to 4) to a send's odds: only the order matters, the scale sets how fast data wins. */
    static final double PRIOR_SCALE = 0.05;
    /** How sure the start is: a table's own few dozen events outweigh it. */
    static final double PRIOR_PRECISION = 10;
    static final double FADE = 0.99;
    /** How widely sampling explores around the mean. */
    static final double NOISE = 0.1;
    static final int COUNTS_MS = 1_000;
    static final double SEND = 1, EDITED_SEND = 0.75, THUMB = 0.5, JOINED = 0.5;
    static final int DAILY_CAP = 30;
    /** Tickets looked at and skipped that teach a table per account a day: well past a long day of scrolling. */
    static final int DAILY_SEEN_CAP = 300;

    static final int D = Features.SIZE;

    private final JdbcTemplate jdbc;

    Learner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A table's model: its precision matrix (row by row) and precision-weighted mean. */
    record Model(double[] a, double[] b) {
        static Model prior() {
            double[] a = new double[D * D];
            double[] b = new double[D];
            for (int i = 0; i < D; i++) {
                a[i * D + i] = PRIOR_PRECISION;
                b[i] = PRIOR_PRECISION * PRIOR_SCALE * HandWeights.WEIGHTS[i];
            }
            return new Model(a, b);
        }

        double[] mean() {
            return Linear.solve(Linear.cholesky(a), b);
        }

        /** A draw from the model: mean plus noise shaped by what it's unsure of. */
        double[] sample(Random random) {
            double[] l = Linear.cholesky(a);
            double[] z = new double[D];
            for (int i = 0; i < D; i++) z[i] = random.nextGaussian() * NOISE;
            double[] mean = Linear.solve(l, b);
            double[] spread = Linear.backward(l, z);
            for (int i = 0; i < D; i++) mean[i] += spread[i];
            return mean;
        }

        /** Fades toward the start, then adds the observation: {@code x xᵀ} only when it's new, {@code reward x}. */
        Model observe(double[] x, double reward, boolean fresh) {
            Model start = prior();
            double[] a2 = new double[D * D];
            double[] b2 = new double[D];
            for (int i = 0; i < D * D; i++) a2[i] = FADE * a[i] + (1 - FADE) * start.a[i];
            for (int i = 0; i < D; i++) b2[i] = FADE * b[i] + (1 - FADE) * start.b[i];
            for (int i = 0; i < D; i++) {
                if (fresh) for (int j = 0; j < D; j++) a2[i * D + j] += x[i] * x[j];
                b2[i] += reward * x[i];
            }
            return new Model(a2, b2);
        }
    }

    /** The table's model, or the start if it hasn't learned yet (or learned on features that have since changed). */
    Model model(UUID tableId) {
        List<Model> rows = jdbc.query("SELECT a, b FROM suggestion_models WHERE table_id = ? AND version = ?",
                (rs, row) -> new Model(doubles(rs.getArray("a")), doubles(rs.getArray("b"))), tableId,
                Features.VERSION);
        return rows.isEmpty() ? Model.prior() : rows.getFirst();
    }

    static double score(double[] weights, double[] x) {
        double score = 0;
        for (int i = 0; i < D; i++) score += weights[i] * x[i];
        return score;
    }

    /** Teaches the table's model one observation, holding its row so updates at one table queue. */
    @Transactional(propagation = Propagation.MANDATORY)
    void observe(UUID tableId, double[] x, double reward, boolean fresh) {
        if (x.length != D) return;
        jdbc.update("""
                INSERT INTO suggestion_models (table_id, version, a, b) VALUES (?, ?, '{}', '{}')
                ON CONFLICT (table_id) DO NOTHING
                """, tableId, Features.VERSION);
        Model current = jdbc.query("SELECT version, a, b FROM suggestion_models WHERE table_id = ? FOR UPDATE",
                rs -> {
                    rs.next();
                    double[] a = doubles(rs.getArray("a"));
                    return rs.getInt("version") == Features.VERSION && a.length == D * D
                            ? new Model(a, doubles(rs.getArray("b"))) : Model.prior();
                }, tableId);
        Model next = current.observe(x, reward, fresh);
        jdbc.update("""
                UPDATE suggestion_models SET version = ?, a = ?::double precision[], b = ?::double precision[],
                       updates = updates + 1, updated_at = now()
                WHERE table_id = ?
                """, Features.VERSION, array(next.a()), array(next.b()), tableId);
    }

    /** Tickets of this viewer's feed that have now been on screen long enough teach their table "not sent". */
    @Transactional(propagation = Propagation.MANDATORY)
    void seen(UUID tableId, UUID viewer) {
        List<double[]> counted = jdbc.query("""
                UPDATE suggestions s SET counted = true
                WHERE s.table_id = ? AND s.viewer_id = ? AND NOT s.counted AND s.seen_ms >= ?
                  AND NOT EXISTS (SELECT 1 FROM bets b WHERE b.suggestion_id = s.id)
                RETURNING s.features
                """, (rs, row) -> doubles(rs.getArray("features")), tableId, viewer, COUNTS_MS);
        for (double[] x : counted) {
            if (!allow(tableId, viewer, "seen", DAILY_SEEN_CAP)) return;
            observe(tableId, x, 0, true);
        }
    }

    /** A suggested ticket was sent: as served or edited first. */
    @Transactional(propagation = Propagation.MANDATORY)
    void sent(UUID suggestionId, UUID tableId, UUID viewer, boolean edited) {
        if (!allow(tableId, viewer, "taught", DAILY_CAP)) return;
        record Row(double[] x, boolean counted) {}
        List<Row> rows = jdbc.query("""
                UPDATE suggestions n SET counted = true FROM suggestions o
                WHERE n.id = o.id AND n.id = ?
                RETURNING o.features, o.counted
                """, (rs, row) -> new Row(doubles(rs.getArray("features")), rs.getBoolean("counted")), suggestionId);
        if (rows.isEmpty()) return;
        Row row = rows.getFirst();
        observe(tableId, row.x(), edited ? EDITED_SEND : SEND, !row.counted());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void locked(UUID betId) {
        record Row(UUID tableId, double[] x, double joined) {}
        List<Row> rows = jdbc.query("""
                SELECT b.table_id, s.features,
                       (SELECT count(*) FROM bet_participants p WHERE p.bet_id = b.id)::float8
                       / greatest(1, (SELECT count(*) FROM table_members m WHERE m.table_id = b.table_id)) AS joined
                FROM bets b JOIN suggestions s ON s.id = b.suggestion_id
                WHERE b.id = ?
                """, (rs, row) -> new Row(rs.getObject("table_id", UUID.class), doubles(rs.getArray("features")),
                        Math.min(1, rs.getDouble("joined"))), betId);
        for (Row row : rows) observe(row.tableId(), row.x(), JOINED * row.joined(), false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int voted(UUID betId, UUID userId, int taught, int after) {
        if (taught == after) return taught;
        record Row(UUID tableId, double[] x) {}
        List<Row> rows = jdbc.query("""
                SELECT b.table_id, s.features FROM bets b JOIN suggestions s ON s.id = b.suggestion_id WHERE b.id = ?
                """, (rs, row) -> new Row(rs.getObject("table_id", UUID.class), doubles(rs.getArray("features"))),
                betId);
        if (rows.isEmpty()) return 0;
        Row row = rows.getFirst();
        // Taking back what a vote taught is always allowed; teaching anything new counts toward the daily cap, so
        // flipping or clearing and voting again can't teach past it.
        if (after != 0 && allow(row.tableId(), userId, "taught", DAILY_CAP)) {
            observe(row.tableId(), row.x(), THUMB * (after - taught), false);
            return after;
        }
        if (taught != 0) observe(row.tableId(), row.x(), -THUMB * taught, false);
        return 0;
    }

    /**
     * Counts one more teaching event of this kind by this account at this table today, unless it has reached the cap:
     * whether it may teach.
     */
    private boolean allow(UUID tableId, UUID userId, String kind, int cap) {
        String column = kind.equals("seen") ? "seen" : "taught";
        return !jdbc.queryForList("""
                INSERT INTO suggestion_teaching AS t (table_id, user_id, day, %1$s) VALUES (?, ?, current_date, 1)
                ON CONFLICT (table_id, user_id, day) DO UPDATE SET %1$s = t.%1$s + 1 WHERE t.%1$s < ?
                RETURNING 1
                """.formatted(column), Integer.class, tableId, userId, cap).isEmpty();
    }

    static double[] doubles(java.sql.Array array) throws java.sql.SQLException {
        if (array == null) return new double[0];
        Object[] values = (Object[]) array.getArray();
        double[] out = new double[values.length];
        for (int i = 0; i < values.length; i++) out[i] = values[i] == null ? 0 : ((Number) values[i]).doubleValue();
        return out;
    }

    static String array(double[] values) {
        StringBuilder out = new StringBuilder("{");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) out.append(',');
            out.append(Double.isFinite(values[i]) ? values[i] : 0);
        }
        return out.append('}').toString();
    }

    /** The few linear-algebra steps the model needs, for a small symmetric positive-definite matrix. */
    static final class Linear {
        private Linear() {}

        /** The lower-triangular L with L Lᵀ = a (row by row). */
        static double[] cholesky(double[] a) {
            int n = (int) Math.round(Math.sqrt(a.length));
            double[] l = new double[n * n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j <= i; j++) {
                    double sum = a[i * n + j];
                    for (int k = 0; k < j; k++) sum -= l[i * n + k] * l[j * n + k];
                    if (i == j) {
                        l[i * n + i] = Math.sqrt(Math.max(sum, 1e-9));
                    } else {
                        l[i * n + j] = sum / l[j * n + j];
                    }
                }
            }
            return l;
        }

        /** x with L Lᵀ x = b. */
        static double[] solve(double[] l, double[] b) {
            int n = b.length;
            double[] y = new double[n];
            for (int i = 0; i < n; i++) {
                double sum = b[i];
                for (int k = 0; k < i; k++) sum -= l[i * n + k] * y[k];
                y[i] = sum / l[i * n + i];
            }
            return backward(l, y);
        }

        /** x with Lᵀ x = y: also how z ~ N(0, I) becomes a draw with covariance (L Lᵀ)⁻¹. */
        static double[] backward(double[] l, double[] y) {
            int n = y.length;
            double[] x = new double[n];
            for (int i = n - 1; i >= 0; i--) {
                double sum = y[i];
                for (int k = i + 1; k < n; k++) sum -= l[k * n + i] * x[k];
                x[i] = sum / l[i * n + i];
            }
            return x;
        }
    }
}

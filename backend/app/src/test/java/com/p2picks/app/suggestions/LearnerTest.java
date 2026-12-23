package com.p2picks.app.suggestions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.Random;
import org.junit.jupiter.api.Test;

class LearnerTest {
    private static double[] only(int feature) {
        double[] x = new double[Learner.D];
        x[feature] = 1;
        return x;
    }

    @Test
    void aNewTableRanksByTheHandSetWeights() {
        double[] mean = Learner.Model.prior().mean();
        for (int i = 0; i < Learner.D; i++) {
            assertThat(mean[i]).isCloseTo(Learner.PRIOR_SCALE * HandWeights.WEIGHTS[i], within(1e-9));
        }
    }

    @Test
    void sendsRaiseAFeatureAndUnsentImpressionsLowerIt() {
        int holdem = Features.MODES.indexOf("holdem");
        Learner.Model model = Learner.Model.prior();
        double start = model.mean()[holdem];
        for (int i = 0; i < 20; i++) model = model.observe(only(holdem), Learner.SEND, true);
        assertThat(model.mean()[holdem]).isGreaterThan(start).isGreaterThan(0.5);
        Learner.Model ignored = Learner.Model.prior();
        for (int i = 0; i < 20; i++) ignored = ignored.observe(only(holdem), 0, true);
        assertThat(ignored.mean()[holdem]).isLessThan(start);
    }

    @Test
    void aSendAfterItsImpressionCountsTheTicketOnce() {
        int spreads = Features.MODES.indexOf("spreads");
        Learner.Model counted = Learner.Model.prior().observe(only(spreads), 0, true)
                .observe(only(spreads), Learner.SEND, false);
        Learner.Model direct = Learner.Model.prior().observe(only(spreads), Learner.SEND, true);
        // The same single observation, up to one extra step of fading.
        assertThat(counted.mean()[spreads]).isCloseTo(direct.mean()[spreads], within(0.02));
    }

    @Test
    void fadingReturnsTowardTheStartButNeverBelowIt() {
        int totals = Features.MODES.indexOf("totals");
        Learner.Model model = Learner.Model.prior();
        for (int i = 0; i < 50; i++) model = model.observe(only(totals), Learner.SEND, true);
        double learned = model.mean()[totals];
        int other = Features.MODES.indexOf("holdem");
        for (int i = 0; i < 2_000; i++) model = model.observe(only(other), 0, true);
        double start = Learner.Model.prior().mean()[totals];
        assertThat(model.mean()[totals]).isLessThan(learned).isCloseTo(start, within(0.01));
        // The precision never fades below the start's.
        assertThat(model.a()[totals * Learner.D + totals]).isGreaterThanOrEqualTo(Learner.PRIOR_PRECISION - 1e-9);
    }

    @Test
    void sampleIsSeededAndSpreadsAroundTheMean() {
        Learner.Model model = Learner.Model.prior();
        assertThat(model.sample(new Random(7))).containsExactly(model.sample(new Random(7)));
        double[] mean = model.mean();
        double total = 0;
        int draws = 4_000;
        Random random = new Random(11);
        for (int i = 0; i < draws; i++) total += model.sample(random)[0];
        assertThat(total / draws).isCloseTo(mean[0], within(0.005));
    }

    @Test
    void solveInvertsTheMatrix() {
        double[] a = {4, 2, 0, 2, 5, 1, 0, 1, 3};
        double[] x = Learner.Linear.solve(Learner.Linear.cholesky(a), new double[] {2, 3, 4});
        for (int i = 0; i < 3; i++) {
            double row = 0;
            for (int j = 0; j < 3; j++) row += a[i * 3 + j] * x[j];
            assertThat(row).isCloseTo(new double[] {2, 3, 4}[i], within(1e-9));
        }
    }
}

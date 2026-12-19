package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.p2picks.app.common.JobLeases;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class BetLockSchedulingTest {
    @Test
    void schedulingIsDisabledUnlessExplicitlyEnabled() {
        BetLockWorker worker = mock(BetLockWorker.class);
        new ApplicationContextRunner().withUserConfiguration(BetLockScheduling.class)
                .withBean(BetLockWorker.class, () -> worker)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(BetLockScheduling.class);
                    verifyNoInteractions(worker);
                });
    }

    @Test
    void theGameChangeTriggerRunsOnlyWithTheWorker() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(SportsResolutionTrigger.class)
                .withBean(SportsResolutionWorker.class, () -> mock(SportsResolutionWorker.class))
                .withBean(JobLeases.class, () -> mock(JobLeases.class));
        runner.withPropertyValues("pvpicks.bet-lock-worker.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(SportsResolutionTrigger.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(SportsResolutionTrigger.class));
    }

    @Test
    void enabledSchedulingStartsImmediatelyAndRetriesAfterScanFailure() {
        BetLockWorker worker = mock(BetLockWorker.class);
        doThrow(new IllegalStateException("simulated scan failure")).doNothing().when(worker).poll();
        new ApplicationContextRunner().withUserConfiguration(BetLockScheduling.class)
                .withBean(BetLockWorker.class, () -> worker)
                .withBean(SportsResolutionWorker.class, () -> mock(SportsResolutionWorker.class))
                .withBean(U2PickExpiry.class, () -> mock(U2PickExpiry.class))
                .withBean(CardGameWorker.class, () -> mock(CardGameWorker.class))
                .withBean(JobLeases.class, () -> mock(JobLeases.class))
                .withPropertyValues("pvpicks.bet-lock-worker.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(BetLockScheduling.class);
                    verify(worker, timeout(8000).atLeast(2)).poll();
                });
    }
}

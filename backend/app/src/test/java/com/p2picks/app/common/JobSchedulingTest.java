package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Scheduled jobs run on their own threads, not on the WebSocket broker's, whose heartbeats they'd hold up. */
class JobSchedulingTest {
    @Test
    void jobsRunOnTheirOwnThreads() {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(Broker.class, JobScheduling.class).run(context -> {
                    assertThat(context.getBean(Broker.class).ranOn.get(5, TimeUnit.SECONDS)).startsWith("jobs-");
                    assertThat(context.getBean("taskScheduler", ThreadPoolTaskScheduler.class)
                            .getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(4);
                });
    }

    /** The broker's scheduler, as Spring's WebSocket support defines it, and a job. */
    @Configuration
    @EnableScheduling
    static class Broker {
        final CompletableFuture<String> ranOn = new CompletableFuture<>();

        @Bean
        ThreadPoolTaskScheduler messageBrokerTaskScheduler() {
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.setThreadNamePrefix("MessageBroker-");
            return scheduler;
        }

        @Scheduled(fixedDelay = 60_000)
        void job() {
            ranOn.complete(Thread.currentThread().getName());
        }
    }
}

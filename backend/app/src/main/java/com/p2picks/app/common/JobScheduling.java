package com.p2picks.app.common;

import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * The threads the {@code @Scheduled} jobs run on. Without this bean Spring gives them the only other scheduler, the
 * WebSocket broker's, so a slow job would hold up the heartbeats and clients would drop. Spring picks it by its name,
 * {@code taskScheduler}. Size: {@code spring.task.scheduling.pool.size}.
 */
@Configuration(proxyBeanMethods = false)
class JobScheduling {
    @Bean
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.build();
    }
}

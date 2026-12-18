package com.p2picks.app.config;

import com.p2picks.app.common.AppMode;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * The {@link AppMode} bean, and Flyway, which migrates only once the mode checks out. In production the settings are
 * checked first ({@link ProductionSettings}), so a misconfigured server stops before it touches the database or serves.
 */
@Configuration(proxyBeanMethods = false)
class ModeConfiguration {

    @Bean
    AppMode appMode(Environment environment) {
        return checked(environment);
    }

    @Bean
    FlywayMigrationStrategy checkedMigrationStrategy(Environment environment) {
        return flyway -> {
            checked(environment);
            flyway.migrate();
        };
    }

    private static AppMode checked(Environment environment) {
        AppMode mode = AppMode.of(environment);
        if (mode == AppMode.PROD) ProductionSettings.check(environment);
        return mode;
    }
}

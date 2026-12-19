package com.p2picks.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.p2picks.app.common.AppMode;
import java.io.IOException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockPropertySource;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ProductionSettingsTest {

    /** application-prod.yml as the server runs it, with the values the server's .env.prod supplies. */
    private static StandardEnvironment production(MockPropertySource secrets) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(secrets);
        for (var source : new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        environment.setActiveProfiles("prod");
        return environment;
    }

    private static MockPropertySource complete() {
        return new MockPropertySource()
                .withProperty("PVPICKS_ORIGIN", "https://p2picks.com")
                .withProperty("pvpicks.google.client-id", "client.apps.googleusercontent.com")
                .withProperty("pvpicks.google.client-secret", "secret")
                .withProperty("pvpicks.google.admins", "owner@example.com");
    }

    @Test
    void theProductionProfileStartsWithItsSecrets() throws IOException {
        StandardEnvironment environment = production(complete());
        assertThat(ProductionSettings.problems(environment)).isEmpty();
        assertThat(new ModeConfiguration().appMode(environment)).isEqualTo(AppMode.PROD);
        // Only Caddy's fixed address is trusted to say who the visitor is.
        assertThat(environment.getProperty("server.tomcat.remoteip.internal-proxies")).isEqualTo("10\\.250\\.0\\.10");
    }

    @Test
    void listsEveryProblemAndRefusesBeforeMigrating() throws IOException {
        StandardEnvironment environment = production(new MockPropertySource()
                .withProperty("PVPICKS_ORIGIN", "http://p2picks.com")
                .withProperty("pvpicks.google.token-uri", "http://127.0.0.1:9999/token")
                .withProperty("pvpicks.sports.balldontlie.base-url", "http://127.0.0.1:9999")
                .withProperty("pvpicks.demo.enabled", "true")
                .withProperty("pvpicks.dev-sports.dir", "/dev-sports")
                .withProperty("pvpicks.rate-limits.enabled", "false")
                .withProperty("server.forward-headers-strategy", "none")
                .withProperty("server.tomcat.remoteip.internal-proxies", "10\\.250\\.0\\.\\d+")
                .withProperty("pvpicks.sports.lock-delay-multiplier", "0.5"));

        assertThat(ProductionSettings.problems(environment)).containsExactly(
                "PVPICKS_ORIGIN must be the site's HTTPS origin, like https://p2picks.com",
                "PVPICKS_GOOGLE_CLIENT_ID must be set: Google is production's only sign-in",
                "PVPICKS_GOOGLE_CLIENT_SECRET must be set: Google is production's only sign-in",
                "PVPICKS_GOOGLE_ADMINS must be set: Google is production's only sign-in",
                "pvpicks.google.token-uri is for tests only",
                "pvpicks.sports.balldontlie.base-url is for tests only",
                "pvpicks.demo.enabled must be off: the demo signs anyone in as anyone",
                "pvpicks.dev-sports.dir must be empty: dev sports data is for dev",
                "pvpicks.rate-limits.enabled must stay on",
                "server.forward-headers-strategy must be native (Caddy forwards the client's address)",
                "server.tomcat.remoteip.internal-proxies must name Caddy's address and nothing else",
                "pvpicks.sports.lock-delay-multiplier must be at least 1: scores trail the game");

        Flyway flyway = mock(Flyway.class);
        assertThatThrownBy(() -> new ModeConfiguration().checkedMigrationStrategy(environment).migrate(flyway))
                .isInstanceOf(IllegalStateException.class).hasMessageStartingWith("Production settings refused:");
        assertThatThrownBy(() -> new ModeConfiguration().appMode(environment))
                .isInstanceOf(IllegalStateException.class);
        verify(flyway, never()).migrate();
    }

    @Test
    void theWindowAfterLockMustStayAtLeastFifteenSeconds() throws IOException {
        assertThat(ProductionSettings.problems(production(complete()))).as("GOAT 5 s times 3").isEmpty();
        MockPropertySource once = complete().withProperty("pvpicks.sports.lock-delay-multiplier", "1");
        assertThat(ProductionSettings.problems(production(once))).containsExactly(
                "pvpicks.sports.lock-delay-multiplier makes the window after lock 5 s; it must be at least 15 s");
        assertThat(ProductionSettings.problems(production(once.withProperty("pvpicks.sports.balldontlie.plan.nfl",
                "FREE")))).as("each league has its own window: the NBA's is still 5 s").hasSize(1);
        assertThat(ProductionSettings.problems(production(once
                .withProperty("pvpicks.sports.balldontlie.plan.nba", "ALL_STAR")
                .withProperty("pvpicks.sports.balldontlie.plan.nfl", "ALL_STAR"))))
                .as("All-Star's 15 s times 1 is enough").isEmpty();
        assertThat(ProductionSettings.problems(production(complete()
                .withProperty("pvpicks.sports.lock-delay-multiplier", "1")
                .withProperty("pvpicks.sports.budget-per-minute", "6")))).as("a slow budget lengthens it").isEmpty();
    }

    @Test
    void theOriginIsABareHttpsOrigin() throws IOException {
        for (String origin : new String[] {"https://p2picks.com/", "https://p2picks.com/app", "p2picks.com",
                "https://user@p2picks.com"}) {
            StandardEnvironment environment = production(complete().withProperty("PVPICKS_ORIGIN", origin));
            assertThat(ProductionSettings.problems(environment)).as(origin).hasSize(1);
        }
        assertThat(ProductionSettings.problems(production(complete()
                .withProperty("PVPICKS_ORIGIN", "https://localhost:8443")))).isEmpty();
    }
}

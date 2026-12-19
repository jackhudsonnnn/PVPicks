package com.p2picks.app.config;

import com.p2picks.app.sports.SportsPlan;
import com.p2picks.app.sports.SportsPlans;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.env.Environment;

/**
 * What production refuses to start without, and what it refuses to start with. Every problem is listed at once, so one
 * failed start shows everything to fix. Secrets that every mode needs (the session and retry keys, the database) fail on
 * their own where they're read.
 */
final class ProductionSettings {
    /** The shortest window after lock production accepts (security audit P2-CR1). */
    static final Duration MIN_LOCK_WINDOW = Duration.ofSeconds(15);

    /**
     * Test-only endpoints: production always talks to Google (not FakeGoogle) and to BallDontLie itself, so its keys
     * never go to another host.
     */
    static final List<String> TEST_OVERRIDES = List.of("pvpicks.google.issuer", "pvpicks.google.authorization-uri",
            "pvpicks.google.token-uri", "pvpicks.google.jwk-set-uri", "pvpicks.sports.balldontlie.base-url");

    /** Caddy's fixed address on the edge network (docker-compose.prod.yml), as Tomcat's pattern. */
    static final String CADDY_ADDRESS = "10\\.250\\.0\\.10";

    private ProductionSettings() {}

    static void check(Environment environment) {
        List<String> problems = problems(environment);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Production settings refused:\n- " + String.join("\n- ", problems));
        }
    }

    static List<String> problems(Environment environment) {
        List<String> problems = new ArrayList<>();
        String origin = environment.getProperty("PVPICKS_ORIGIN", "");
        if (!isHttpsOrigin(origin)) {
            problems.add("PVPICKS_ORIGIN must be the site's HTTPS origin, like https://p2picks.com");
        }
        for (String[] required : new String[][] {
                {"pvpicks.google.client-id", "PVPICKS_GOOGLE_CLIENT_ID"},
                {"pvpicks.google.client-secret", "PVPICKS_GOOGLE_CLIENT_SECRET"},
                {"pvpicks.google.admins", "PVPICKS_GOOGLE_ADMINS"}}) {
            if (environment.getProperty(required[0], "").isBlank()) {
                problems.add(required[1] + " must be set: Google is production's only sign-in");
            }
        }
        for (String override : TEST_OVERRIDES) {
            if (environment.containsProperty(override)) problems.add(override + " is for tests only");
        }
        if (environment.getProperty("pvpicks.demo.enabled", Boolean.class, false)) {
            problems.add("pvpicks.demo.enabled must be off: the demo signs anyone in as anyone");
        }
        if (!environment.getProperty("pvpicks.dev-sports.dir", "").isBlank()) {
            problems.add("pvpicks.dev-sports.dir must be empty: dev sports data is for dev");
        }
        if (!environment.getProperty("pvpicks.rate-limits.enabled", Boolean.class, true)) {
            problems.add("pvpicks.rate-limits.enabled must stay on");
        }
        // Behind Caddy, every request comes from Caddy's address. Without trusting its X-Forwarded-For (and only its),
        // per-address limits would count the whole internet as one visitor.
        if (!"native".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy", ""))) {
            problems.add("server.forward-headers-strategy must be native (Caddy forwards the client's address)");
        }
        if (!CADDY_ADDRESS.equals(environment.getProperty("server.tomcat.remoteip.internal-proxies", ""))) {
            problems.add("server.tomcat.remoteip.internal-proxies must name Caddy's address and nothing else");
        }
        // Below 1, a score the feed delivers just after lock could still decide a ticket (security audit P2-CR1).
        double lockDelay = environment.getProperty("pvpicks.sports.lock-delay-multiplier", Double.class, 1.0);
        if (lockDelay < 1) {
            problems.add("pvpicks.sports.lock-delay-multiplier must be at least 1: scores trail the game");
        } else {
            // The shortest league's window, from the plans and budget: at least the All-Star era's 15 s (GOAT's 5 s
            // times 3).
            Duration window = SportsPlans.fastestLiveRefresh(
                    environment.getProperty("pvpicks.sports.balldontlie.plan.nba", SportsPlan.class, SportsPlan.ALL_STAR),
                    environment.getProperty("pvpicks.sports.balldontlie.plan.nfl", SportsPlan.class, SportsPlan.ALL_STAR),
                    environment.getProperty("pvpicks.sports.budget-per-minute", Integer.class, 0))
                    .multipliedBy(Math.round(lockDelay * 1000)).dividedBy(1000);
            if (window.compareTo(MIN_LOCK_WINDOW) < 0) {
                problems.add("pvpicks.sports.lock-delay-multiplier makes the window after lock " + window.toSeconds()
                        + " s; it must be at least " + MIN_LOCK_WINDOW.toSeconds() + " s");
            }
        }
        return problems;
    }

    private static boolean isHttpsOrigin(String origin) {
        try {
            URI uri = URI.create(origin);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawPath().isEmpty()
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getRawUserInfo() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}

package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.p2picks.app.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Reads trust the session filter and the route rules to have checked who's calling (they don't check again), so this
 * walks every served route: signed out it's a 401, a player gets 403 on admin routes and an admin 403 on player ones.
 * Only the public ways in and the routes both roles use are exempt; a new public route means reviewing it here.
 */
class RouteAccessIntegrationTest extends IntegrationTestSupport {
    /**
     * Served to anyone: the ways in, health, the public config, and the dev page and handbook (dev only). Google's
     * pending sign-up answers only from its own signed cookie (GoogleSignInIntegrationTest).
     */
    private static final Set<String> PUBLIC = Set.of("POST /auth/login", "POST /auth/code", "GET /auth/csrf",
            "GET /actuator/health", "GET /config", "GET /auth/google/pending", "POST /auth/google/sign-up");
    /** Signed-in routes both an admin and a player use. */
    private static final Set<String> EITHER_ROLE = Set.of("POST /auth/password", "GET /me", "POST /auth/logout",
            "POST /perf");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private record Route(HttpMethod method, String path, String template) {
        String key() {
            return method.name() + " " + template;
        }

        boolean admin() {
            return template.equals("/admin") || template.startsWith("/admin/");
        }
    }

    private List<Route> routes() {
        List<Route> routes = new ArrayList<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            Class<?> type = handler.getBeanType();
            if (!type.getPackageName().startsWith("com.p2picks.app") || type.getEnclosingClass() != null) return;
            for (String pattern : info.getPatternValues()) {
                if (pattern.startsWith("/dev/") || pattern.startsWith("/docs") || pattern.equals("/error")) continue;
                String path = pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
                var methods = info.getMethodsCondition().getMethods();
                if (methods.isEmpty()) {
                    routes.add(new Route(HttpMethod.GET, path, pattern));
                } else {
                    methods.forEach(method -> routes.add(new Route(HttpMethod.valueOf(method.name()), path, pattern)));
                }
            }
        });
        assertThat(routes).hasSizeGreaterThan(50);
        return routes;
    }

    private MockHttpServletRequestBuilder call(Route route, Csrf csrf, Cookie... cookies) {
        MockHttpServletRequestBuilder builder = request(route.method(), route.path())
                .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                .header("Idempotency-Key", UUID.randomUUID().toString());
        List<Cookie> all = new ArrayList<>(List.of(cookies));
        all.add(csrf.cookie());
        return builder.cookie(all.toArray(Cookie[]::new));
    }

    @Test
    void everyRouteRefusesTheSignedOutAndTheWrongRole() throws Exception {
        jdbc.update("INSERT INTO users (id, username, hue, password_hash, role, status) VALUES "
                + "(?, 'routeplayer', 1, ?, 'PLAYER', 'ACTIVE'), (?, 'routeadmin', 1, ?, 'ADMIN', 'ACTIVE')",
                UUID.randomUUID(), passwords.encode("a secure test password"),
                UUID.randomUUID(), passwords.encode("a secure test password"));
        Cookie player = loginAs("routeplayer");
        Cookie admin = loginAs("routeadmin");
        Csrf csrf = csrf();
        List<String> wrong = new ArrayList<>();
        for (Route route : routes()) {
            if (PUBLIC.contains(route.key())) continue;
            int signedOut = mvc.perform(call(route, csrf)).andReturn().getResponse().getStatus();
            if (signedOut != 401) wrong.add(route.key() + " signed out: " + signedOut);
            if (EITHER_ROLE.contains(route.key())) continue;
            Cookie other = route.admin() ? player : admin;
            int wrongRole = mvc.perform(call(route, csrf, other)).andReturn().getResponse().getStatus();
            if (wrongRole != 403) wrong.add(route.key() + " as " + (route.admin() ? "player" : "admin") + ": " + wrongRole);
        }
        assertThat(wrong).as("routes that don't refuse").isEmpty();
    }

    @Test
    void onlyTheAppsOwnPagesMayLoadAResponse() throws Exception {
        for (MockHttpServletRequestBuilder call : List.of(
                request(HttpMethod.GET, "/config"), request(HttpMethod.GET, "/me"), request(HttpMethod.GET, "/tables"))) {
            assertThat(mvc.perform(call).andReturn().getResponse().getHeader("Cross-Origin-Resource-Policy"))
                    .isEqualTo("same-origin");
        }
    }
}

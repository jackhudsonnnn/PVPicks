package com.p2picks.app.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.UrlPathHelper;

/**
 * Per-account limits on the endpoints people could spam (Limits and events, item 4): chat, reactions, polls,
 * proposals, picks, search, follows, blocks, feedback, reports, creating tables, adding members and member search.
 * On top of those, every write (POST, PUT, PATCH, DELETE) counts toward one {@link #WRITES_PER_MINUTE} budget per
 * account ({@link #BACKSTOP}), and every read toward {@link #READ_BACKSTOP}. Write endpoints without a rule of their own are listed in {@link #EXEMPT} with the
 * reason; a test fails when a new one is neither. Signed-out requests count by address. Over a limit, the request
 * gets 429 {@code rate_limited} with Retry-After. {@code pvpicks.rate-limits.enabled=false} turns them off (the
 * shared integration-test context does, and tests the limits directly).
 */
@Configuration(proxyBeanMethods = false)
public class RateLimits implements WebMvcConfigurer {
    /** One limited operation: the methods and path pattern it covers, and its budget per window. */
    public record Rule(String bucket, Set<String> methods, String pattern, int limit, Duration window) {}

    static final Duration MINUTE = Duration.ofMinutes(1);
    public static final List<Rule> RULES = List.of(
            new Rule("chat.send", Set.of("POST"), "/tables/*/messages", 30, MINUTE),
            new Rule("chat.poll", Set.of("POST"), "/tables/*/polls", 5, MINUTE),
            new Rule("chat.vote", Set.of("PUT", "DELETE"), "/messages/*/vote", 30, MINUTE),
            new Rule("chat.reaction", Set.of("PUT", "DELETE"), "/messages/*/reaction", 60, MINUTE),
            new Rule("chat.gif-favorite", Set.of("PUT", "DELETE"), "/me/gif-favorites/*", 60, MINUTE),
            new Rule("bets.propose", Set.of("POST"), "/tables/*/bets", 10, MINUTE),
            new Rule("bets.pick", Set.of("PUT", "DELETE"), "/bets/*/pick", 30, MINUTE),
            new Rule("bets.game.seat", Set.of("PUT", "DELETE"), "/bets/*/game/seat", 30, MINUTE),
            // A Jackblack hand can take many hits and splits, a Hold'em hand many raises; turn timers run out first.
            new Rule("bets.game.act", Set.of("POST"), "/bets/*/game/actions", 120, MINUTE),
            new Rule("bets.rematch", Set.of("POST"), "/bets/*/rematch", 10, MINUTE),
            // Thumbs: one per bet you're in; tapping through a long ticket list stays well under this.
            new Rule("bets.vote", Set.of("PUT"), "/bets/*/vote", 60, MINUTE),
            // Suggested bets: a page is 10 tickets, so even flicking through one a second is 6 pages a minute.
            new Rule("suggestions.page", Set.of("POST"), "/tables/*/suggestions", 30, MINUTE),
            // Times on screen go in batches every few seconds while the feed is open, and when it closes.
            new Rule("suggestions.seen", Set.of("POST"), "/tables/*/suggestions/seen", 60, MINUTE),
            // The propose form asks again as its setup changes (debounced): a few a second at most while editing.
            new Rule("bets.sports-draft", Set.of("GET"), "/modes/*/draft", 300, MINUTE),
            new Rule("users.search", Set.of("GET"), "/users", 30, MINUTE),
            // Each call resolves up to 50 people; a page of people is one or two calls.
            new Rule("users.profiles", Set.of("GET"), "/profiles", 120, MINUTE),
            new Rule("social.follow", Set.of("POST", "DELETE"), "/follows/*", 30, MINUTE),
            new Rule("social.block", Set.of("POST", "DELETE"), "/blocks/*", 30, MINUTE),
            // Share links: each is for one person, so inviting a whole group is a link each. Rows go after 7 days.
            new Rule("social.friend-link", Set.of("POST"), "/me/friend-links", 60, Duration.ofHours(1)),
            new Rule("tables.invite-link", Set.of("POST"), "/tables/*/invite-links", 60, Duration.ofHours(1)),
            new Rule("feedback", Set.of("POST"), "/feedback", 5, Duration.ofHours(1)),
            // Also one open report per person and 20 new a day (ReportService).
            new Rule("reports", Set.of("POST"), "/reports", 10, Duration.ofHours(1)),
            // Growing tables and sending requests (membership limits cap the totals; these cap the pace).
            new Rule("tables.create", Set.of("POST"), "/tables", 10, Duration.ofHours(1)),
            new Rule("tables.add", Set.of("POST"), "/tables/*/members", 30, Duration.ofHours(1)),
            new Rule("tables.member_search", Set.of("GET"), "/tables/*/members", 60, MINUTE),
            // Each page totals the whole settle period, so scrolling an old settle is bounded well below the backstop.
            new Rule("tables.settle_tickets", Set.of("GET"), "/tables/*/settles/*/tickets", 60, MINUTE),
            // Starting points: each Settle table posts a chat card to everyone, and each starting-points change moves
            // everyone's points. A host settles a few times a night at most and sets the start once or twice.
            new Rule("points.settle", Set.of("POST"), "/tables/*/settle-points", 10, Duration.ofHours(1)),
            new Rule("points.start", Set.of("PUT"), "/tables/*/starting-points", 20, Duration.ofHours(1)),
            // Ticking Settled down a list after a settle, and fixing a mis-tap now and then.
            new Rule("points.settled", Set.of("PUT"), "/standings/*/settled", 60, MINUTE),
            // New accounts from Google sign-in, per address: a whole party signing up on one Wi-Fi fits.
            new Rule("auth.sign-up", Set.of("POST"), "/auth/google/sign-up", 30, Duration.ofHours(1)),
            // Finishing a Google sign-in, per address: everyone at a party signing in on one Wi-Fi, more than once.
            new Rule("auth.sign-in", Set.of("POST"), "/auth/google/sign-in", 60, Duration.ofHours(1)),
            // What's waiting after Google sign-in: read once or twice per sign-in.
            new Rule("auth.pending", Set.of("GET"), "/auth/google/pending", 60, MINUTE),
            // Browsers send timings about once a minute and when the tab hides.
            new Rule("perf", Set.of("POST"), "/perf", 10, MINUTE));

    public static final int WRITES_PER_MINUTE = 120;
    static final Set<String> WRITES = Set.of("POST", "PUT", "PATCH", "DELETE");
    /** Every write, whatever its own rule: a ceiling no honest client reaches. */
    public static final Rule BACKSTOP = new Rule("writes", WRITES, "/**", WRITES_PER_MINUTE, MINUTE);

    /**
     * Every read (GET, and HEAD, which runs the GET handler), per account: a ceiling no honest client reaches. The
     * busiest measured was about 320 a minute (one person, several tabs); a script hammering reads stops here.
     */
    public static final int READS_PER_MINUTE = 1200;
    public static final Rule READ_BACKSTOP = new Rule("reads", Set.of("GET"), "/**", READS_PER_MINUTE, MINUTE);

    /**
     * Write endpoints ("METHOD pattern", {@code *} for a path variable) without a rule of their own, and why the
     * backstop is enough. {@code RateLimitCoverageTest} fails on a write endpoint that has neither.
     */
    public static final Map<String, String> EXEMPT = Map.ofEntries(
            Map.entry("POST /auth/logout", "Ends your own session."),
            Map.entry("POST /auth/logout-others", "Ends your own other sessions; a repeat ends none."),
            Map.entry("POST /me/delete", "Your own account, once; confirmed by typing your username."),
            Map.entry("PATCH /me/profile", "Your own profile; usernames are unique, nothing fans out."),
            Map.entry("PUT /me/invite-preferences", "Your own setting."),
            Map.entry("POST /invites/*/respond", "Once per request; requests are capped at 100 waiting."),
            Map.entry("POST /share-links/*/accept", "Works once per link, and a token is too random to guess."),
            Map.entry("PUT /tables/*/last-read", "Your own read marker; idempotent."),
            Map.entry("PATCH /tables/*", "Hosts only."),
            Map.entry("DELETE /tables/*", "Hosts only, once."),
            Map.entry("PATCH /tables/*/settings", "Hosts only."),
            Map.entry("PUT /tables/*/host/*", "The host only, and each handover gives the role away."),
            Map.entry("PUT /tables/*/members/*/permissions", "Hosts only."),
            Map.entry("POST /tables/*/members/*/top-up", "Hosts only, and only for a player who is down, so it takes "
                    + "losses in between to repeat."),
            Map.entry("DELETE /tables/*/members/*", "Hosts, or leaving yourself; once per member."),
            Map.entry("POST /bets/*/settle", "Only the bet's settler (its settler rule), once per bet."),
            Map.entry("POST /bets/*/override", "Hosts only, until the result is in a standing."),
            Map.entry("DELETE /admin/players/*", "Admins only; washes the player's open bets."),
            Map.entry("POST /admin/reports/*/dismiss", "Admins only, once per report."),
            Map.entry("POST /admin/reports/*/strike", "Admins only, once per report."),
            Map.entry("POST /admin/users/*/unfreeze", "Admins only."),
            Map.entry("POST /admin/users/*/clear-strikes", "Admins only."),
            Map.entry("PUT /admin/feedback/*", "Admins only; idempotent."),
            Map.entry("PUT /admin/bet-box/*/verdict", "Admins only; idempotent."),
            Map.entry("POST /admin/signup-requests/*/approve", "Admins only; a request is approved once."),
            Map.entry("DELETE /admin/signup-requests/*", "Admins only; idempotent."),
            Map.entry("POST /tables/*/bet-box", "6 a minute and 60 a day per account, with the mode list as the "
                    + "way on (BetBoxService); never creates a bet."),
            Map.entry("POST /tables/*/bet-box/*/next-step", "Once per typed bet; the first report stands."),
            Map.entry("POST /dev/demo/sign-in", "Dev profile only."),
            Map.entry("POST /dev/demo/reset", "Dev profile only."),
            Map.entry("POST /dev/sports/*/*/*", "Dev profile only."));

    private final RateLimiter limiter;
    private final boolean enabled;

    RateLimits(RateLimiter limiter, @Value("${pvpicks.rate-limits.enabled:true}") boolean enabled) {
        this.limiter = limiter;
        this.enabled = enabled;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (enabled) registry.addInterceptor(new Interceptor(limiter, RULES, List.of(BACKSTOP, READ_BACKSTOP)));
    }

    /**
     * Checks each request against the first matching rule, then against every backstop that matches it.
     */
    public static final class Interceptor implements HandlerInterceptor {
        private static final AntPathMatcher PATHS = new AntPathMatcher();
        private static final Pattern VARIABLE = Pattern.compile("\\{[^}]+}");
        private final RateLimiter limiter;
        private final List<Rule> rules;
        private final List<Rule> backstops;

        public Interceptor(RateLimiter limiter, List<Rule> rules) {
            this(limiter, rules, List.of());
        }

        public Interceptor(RateLimiter limiter, List<Rule> rules, Rule backstop) {
            this(limiter, rules, List.of(backstop));
        }

        public Interceptor(RateLimiter limiter, List<Rule> rules, List<Rule> backstops) {
            this.limiter = limiter;
            this.rules = rules;
            this.backstops = backstops;
        }

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                throws IOException {
            String path = route(request);
            for (Rule rule : rules) {
                if (!matches(rule, request.getMethod(), path)) continue;
                if (!allowed(rule, request, response)) return false;
                break;
            }
            for (Rule backstop : backstops) {
                if (matches(backstop, request.getMethod(), path) && !allowed(backstop, request, response)) return false;
            }
            return true;
        }

        static boolean matches(Rule rule, String method, String path) {
            // MVC answers HEAD with the GET handler (the whole query runs, only the body is dropped), so it spends GET's
            // budget.
            String routed = "HEAD".equals(method) ? "GET" : method;
            return rule.methods().contains(routed) && PATHS.match(rule.pattern(), path);
        }

        /**
         * The route the request reached, path variables as {@code *} ({@code /tables/{tableId}/messages} becomes
         * {@code /tables/*}{@code /messages}), the form rules are written in and {@code EndpointCoverageTest}
         * checks. Rules match the route Spring chose, never the raw URI: MVC routes on the decoded path, so
         * {@code /%75sers} reaches {@code /users} and would otherwise skip its rule. Without a matched pattern
         * (nothing routed it), the decoded path.
         */
        static String route(HttpServletRequest request) {
            if (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern) {
                return VARIABLE.matcher(pattern).replaceAll("*");
            }
            return UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        }

        private boolean allowed(Rule rule, HttpServletRequest request, HttpServletResponse response)
                throws IOException {
            RateLimiter.Decision decision = limiter.acquire(rule.bucket(), subject(request), rule.limit(),
                    rule.window());
            if (decision.allowed()) return true;
            response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            ApiErrors.write(response, 429, "rate_limited", "You're doing that too often. Try again "
                    + ApiErrors.in(Math.max(1, decision.retryAfterSeconds())) + ".");
            return false;
        }

        private static String subject(HttpServletRequest request) {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication instanceof JwtAuthenticationToken jwt) return "user:" + jwt.getToken().getSubject();
            return "address:" + request.getRemoteAddr();
        }
    }
}

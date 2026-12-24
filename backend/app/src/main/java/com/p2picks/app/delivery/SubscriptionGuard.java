package com.p2picks.app.delivery;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Authorizes inbound STOMP frames. CSRF is checked on CONNECT before this runs. Clients may only connect, leave,
 * and subscribe to their own personal feeds or to the feeds of a table they currently belong to. Every other frame
 * is refused.
 */
@Component
class SubscriptionGuard implements ChannelInterceptor {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SubscriptionGuard.class);
    /** Limit hits log at most once this often, so a runaway client can't flood the log. */
    private static final long LOG_EVERY_MS = 10_000;
    private final java.util.concurrent.atomic.AtomicLong lastLimitLog = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong unloggedLimitHits = new java.util.concurrent.atomic.AtomicLong();
    static final Pattern TABLE_FEED = Pattern.compile("^/user/queue/tables/([0-9a-fA-F-]{36})(/bets|/chat)?$");
    static final Set<String> PERSONAL_FEEDS = Set.of(
            "/user" + RealtimeGateway.PERSONAL_DESTINATION,
            "/user" + RealtimeGateway.TICKER_DESTINATION);

    /**
     * The most one connect subscribes: the personal feeds and the open table's feeds. Home hears every table on the
     * personal feed (docs/site/adr/0006-realtime-fan-out.md), so the table count doesn't matter.
     */
    static final int FULL_CONNECT = PERSONAL_FEEDS.size() + RealtimeGateway.TableFeed.values().length;
    /** Opening another table subscribes its feeds; a quick hand clicks through about this many a minute. */
    static final int TABLE_SWITCHES = 20;
    /**
     * Subscriptions per account per minute: five times a minute of fast table switching plus a full reconnect, so an
     * honest account never reaches it, while a runaway client is still stopped before the authorization queries.
     */
    static final int SUBSCRIBE_LIMIT = 5 * (FULL_CONNECT + TABLE_SWITCHES * RealtimeGateway.TableFeed.values().length);

    /** A refused subscription because of {@link #SUBSCRIBE_LIMIT}; the ERROR frame carries the wait. */
    static final class SubscriptionLimitReached extends AccessDeniedException {
        private final long retryAfterSeconds;

        SubscriptionLimitReached(long retryAfterSeconds) {
            super("Too many realtime subscriptions. Try again " + com.p2picks.app.common.ApiErrors.in(retryAfterSeconds) + ".");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    private final RealtimeSessions sessions;
    private final RealtimeAccess access;
    private final com.p2picks.app.common.RateLimiter limiter;
    private final boolean limited;

    SubscriptionGuard(RealtimeSessions sessions, RealtimeAccess access, com.p2picks.app.common.RateLimiter limiter,
            @org.springframework.beans.factory.annotation.Value("${pvpicks.rate-limits.enabled:true}") boolean limited) {
        this.sessions = sessions;
        this.access = access;
        this.limiter = limiter;
        this.limited = limited;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor stomp = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (stomp == null || stomp.getCommand() == null) return message; // A heartbeat.
        StompCommand command = stomp.getCommand();
        switch (command) {
            case CONNECT, STOMP -> sessions.connected(stomp.getSessionId(), login(stomp));
            case SUBSCRIBE -> authorizeSubscription(stomp);
            case UNSUBSCRIBE, DISCONNECT -> { }
            // Everything else, not only SEND: Spring routes a client's MESSAGE frame like the server's own, straight
            // into another player's feed.
            default -> throw new AccessDeniedException("Clients cannot publish messages.");
        }
        return message;
    }

    private void authorizeSubscription(StompHeaderAccessor stomp) {
        UUID userId = UUID.fromString(login(stomp).getSubject());
        // Each subscription runs authorization queries, so a runaway client is capped before them.
        if (limited) {
            com.p2picks.app.common.RateLimiter.Decision decision = limiter.acquire("ws.subscribe", "user:" + userId,
                    SUBSCRIBE_LIMIT, java.time.Duration.ofMinutes(1));
            if (!decision.allowed()) {
                // The abuse signal worth seeing. Other refusals (a stale tab after leaving a table) are routine, and
                // Spring doesn't log a refused SUBSCRIBE at ERROR.
                logLimitHit(userId);
                throw new SubscriptionLimitReached(Math.max(1, decision.retryAfterSeconds()));
            }
        }
        if (sessions.valid(Set.of(stomp.getSessionId())).isEmpty()) {
            throw new AccessDeniedException("The session has ended.");
        }
        String destination = stomp.getDestination();
        if (destination != null && PERSONAL_FEEDS.contains(destination)) return;
        Matcher table = destination == null ? null : TABLE_FEED.matcher(destination);
        if (table != null && table.matches()) {
            UUID tableId;
            try {
                tableId = UUID.fromString(table.group(1));
            } catch (IllegalArgumentException exception) {
                throw new AccessDeniedException("Unknown destination.");
            }
            if (access.currentMembers(tableId, Set.of(userId)).contains(userId)) return;
        }
        throw new AccessDeniedException("Subscription not permitted.");
    }

    private void logLimitHit(UUID userId) {
        long now = System.currentTimeMillis();
        long last = lastLimitLog.get();
        if (now - last >= LOG_EVERY_MS && lastLimitLog.compareAndSet(last, now)) {
            log.warn("Realtime subscription limit reached for user {} ({} more refused since the last report)", userId,
                    unloggedLimitHits.getAndSet(0));
        } else {
            unloggedLimitHits.incrementAndGet();
        }
    }

    private static Jwt login(StompHeaderAccessor stomp) {
        if (stomp.getUser() instanceof JwtAuthenticationToken authentication) return authentication.getToken();
        throw new AccessDeniedException("Authentication required.");
    }
}

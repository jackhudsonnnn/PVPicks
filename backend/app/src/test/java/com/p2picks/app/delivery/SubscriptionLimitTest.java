package com.p2picks.app.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.p2picks.app.common.RateLimiter;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.csrf.InvalidCsrfTokenException;
import org.springframework.security.web.csrf.DefaultCsrfToken;

/**
 * The subscription limit fits an honest account at the table cap, and a refusal tells the client why and when to
 * come back, so it waits instead of reconnecting into the same refusal every second.
 */
class SubscriptionLimitTest {
    private final RealtimeSessions sessions = mock(RealtimeSessions.class);
    private final RateLimiter limiter = mock(RateLimiter.class);
    private final SubscriptionGuard guard = new SubscriptionGuard(sessions, mock(RealtimeAccess.class), limiter, true);

    private static Message<byte[]> subscribe(String destination) {
        StompHeaderAccessor stomp = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        stomp.setSessionId("socket");
        stomp.setDestination(destination);
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(UUID.randomUUID().toString()).build();
        stomp.setUser(new JwtAuthenticationToken(jwt));
        return MessageBuilder.createMessage(new byte[0], stomp.getMessageHeaders());
    }

    private static StompHeaderAccessor error(Message<byte[]> client, Throwable ex) {
        return StompHeaderAccessor.wrap(new StompErrors()
                .handleClientMessageProcessingError(client, new MessageDeliveryException(client, ex)));
    }

    @Test
    void fiveTimesAMinuteOfFastTableSwitchingFits() {
        // Home listens on the personal feed only; a connect adds the open table's view, bets and chat feeds.
        int fullConnect = SubscriptionGuard.PERSONAL_FEEDS.size() + 3;
        assertThat(SubscriptionGuard.FULL_CONNECT).isEqualTo(fullConnect);
        assertThat(SubscriptionGuard.SUBSCRIBE_LIMIT).isGreaterThanOrEqualTo(5 * (fullConnect + 20 * 3));
        assertThat(SubscriptionGuard.SUBSCRIBE_LIMIT).as("a third of the old per-table sizing").isLessThan(400);
    }

    @Test
    void aRefusalCarriesItsReasonAndTheWait() {
        when(limiter.acquire(eq("ws.subscribe"), anyString(), anyInt(), any()))
                .thenReturn(new RateLimiter.Decision(false, 42));
        Message<byte[]> frame = subscribe("/user/queue/me");
        Throwable refused = org.assertj.core.api.Assertions.catchThrowable(() -> guard.preSend(frame, null));
        assertThat(refused).isInstanceOf(SubscriptionGuard.SubscriptionLimitReached.class);

        StompHeaderAccessor error = error(frame, refused);
        assertThat(error.getCommand()).isEqualTo(StompCommand.ERROR);
        assertThat(error.getMessage()).isEqualTo("Too many realtime subscriptions. Try again in 42 seconds.");
        assertThat(error.getFirstNativeHeader(StompErrors.RETRY_AFTER)).isEqualTo("42");
    }

    @Test
    void underTheLimitAPersonalFeedIsAllowed() {
        when(limiter.acquire(eq("ws.subscribe"), anyString(), anyInt(), any()))
                .thenReturn(new RateLimiter.Decision(true, 0));
        when(sessions.valid(Set.of("socket"))).thenReturn(Set.of("socket"));
        Message<byte[]> frame = subscribe("/user/queue/me");
        assertThat(guard.preSend(frame, null)).isSameAs(frame);
    }

    @Test
    void otherRefusalsSayWhyWithoutAWaitAndNeverEchoTheCsrfToken() {
        Message<byte[]> frame = subscribe("/user/queue/elsewhere");
        StompHeaderAccessor denied = error(frame, new AccessDeniedException("Subscription not permitted."));
        assertThat(denied.getMessage()).isEqualTo("Subscription not permitted.");
        assertThat(denied.getFirstNativeHeader(StompErrors.RETRY_AFTER)).isNull();

        StompHeaderAccessor csrf = error(frame,
                new InvalidCsrfTokenException(new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "expected"), "sent-secret"));
        assertThat(csrf.getMessage()).isEqualTo("Missing or invalid CSRF token.").doesNotContain("sent-secret");

        assertThat(error(frame, new IllegalStateException("internal detail")).getMessage())
                .isEqualTo("The server refused this frame.");
    }
}

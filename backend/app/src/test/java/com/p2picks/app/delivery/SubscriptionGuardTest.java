package com.p2picks.app.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.p2picks.app.common.RateLimiter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;

/**
 * Which STOMP frames a client may send. Spring routes a client's MESSAGE frame like the server's own, so anything not
 * named here must be refused, including commands a later STOMP or Spring version adds.
 */
class SubscriptionGuardTest {
    private final SubscriptionGuard guard = new SubscriptionGuard(mock(RealtimeSessions.class),
            mock(RealtimeAccess.class), mock(RateLimiter.class), true);

    private static Message<byte[]> frame(StompHeaderAccessor stomp) {
        stomp.setSessionId("socket");
        return MessageBuilder.createMessage(new byte[0], stomp.getMessageHeaders());
    }

    @ParameterizedTest
    @EnumSource(value = StompCommand.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"CONNECT", "STOMP", "SUBSCRIBE", "UNSUBSCRIBE", "DISCONNECT"})
    void everyOtherCommandIsRefused(StompCommand command) {
        StompHeaderAccessor stomp = StompHeaderAccessor.create(command);
        stomp.setDestination("/user/someone-else/queue/me");
        Message<byte[]> frame = frame(stomp);
        assertThatThrownBy(() -> guard.preSend(frame, null)).isInstanceOf(AccessDeniedException.class)
                .hasMessage("Clients cannot publish messages.");
    }

    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"UNSUBSCRIBE", "DISCONNECT"})
    void leavingAFeedOrTheConnectionIsAllowed(StompCommand command) {
        Message<byte[]> frame = frame(StompHeaderAccessor.create(command));
        assertThat(guard.preSend(frame, null)).isSameAs(frame);
    }

    @Test
    void heartbeatsAreAllowed() {
        Message<byte[]> frame = frame(StompHeaderAccessor.createForHeartbeat());
        assertThat(guard.preSend(frame, null)).isSameAs(frame);
    }
}

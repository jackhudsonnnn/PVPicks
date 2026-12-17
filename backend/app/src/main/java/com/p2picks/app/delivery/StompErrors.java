package com.p2picks.app.delivery;

import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * The ERROR frame for a refused client frame. Spring's default puts its own wrapper's text in {@code message}
 * ("Failed to send message to ExecutorSubscribableChannel…"), so a client can't tell a refused subscription from a
 * limit. This sends the guard's own reason, and a {@code retry-after} header (seconds) when a limit refused it.
 */
final class StompErrors extends StompSubProtocolErrorHandler {
    static final String RETRY_AFTER = "retry-after";

    @Override
    public Message<byte[]> handleClientMessageProcessingError(@Nullable Message<byte[]> clientMessage, Throwable ex) {
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage(reason(ex));
        if (find(ex) instanceof SubscriptionGuard.SubscriptionLimitReached limit) {
            error.setNativeHeader(RETRY_AFTER, Long.toString(limit.retryAfterSeconds()));
        }
        error.setLeaveMutable(true);
        return handleInternal(error, new byte[0], ex,
                clientMessage == null ? null : StompHeaderAccessor.wrap(clientMessage));
    }

    /** Only messages this app wrote reach the client; a CSRF failure would otherwise echo the token it was sent. */
    static String reason(Throwable ex) {
        AccessDeniedException denied = find(ex);
        if (denied instanceof CsrfException) return "Missing or invalid CSRF token.";
        if (denied != null && denied.getMessage() != null) return denied.getMessage();
        return "The server refused this frame.";
    }

    @Nullable
    private static AccessDeniedException find(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof AccessDeniedException denied) return denied;
        }
        return null;
    }
}

package com.p2picks.app.common;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

/**
 * How an authenticated, idempotent write ended when it didn't throw a {@link Refusal}: done, a replay of a retry key
 * that already succeeded, or one of the standard answers every write shares. The controller names what was missing
 * (the 404's message) and, where it differs from the default, why the player may not (the 403's).
 */
public enum WriteOutcome {
    DONE, REPLAYED, CONFLICT, UNAUTHORIZED, FORBIDDEN, NOT_FOUND;

    public static final String KEY_REUSED = "This request was already sent with different details. Refresh and try again.";
    public static final String NOT_ALLOWED = "You don't have permission to do that.";

    public boolean succeeded() {
        return this == DONE || this == REPLAYED;
    }

    /** 204 for a write that succeeded, else its standard error; {@code notFound} is the 404's message. */
    public ResponseEntity<?> noContent(String notFound) {
        return noContent(notFound, NOT_ALLOWED);
    }

    /** 204 for a write that succeeded, else its standard error with these 404 and 403 messages. */
    public ResponseEntity<?> noContent(String notFound, String forbidden) {
        return succeeded() ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
                : error(notFound, forbidden);
    }

    /** The standard error for an outcome that didn't succeed. */
    public ResponseEntity<Map<String, String>> error(String notFound) {
        return error(notFound, NOT_ALLOWED);
    }

    /** The standard error for an outcome that didn't succeed, with these 404 and 403 messages. */
    public ResponseEntity<Map<String, String>> error(String notFound, String forbidden) {
        return switch (this) {
            case CONFLICT -> ApiErrors.keyReused();
            case UNAUTHORIZED -> ApiErrors.unauthorized();
            case FORBIDDEN -> ApiErrors.error(403, "forbidden", forbidden);
            case NOT_FOUND -> ApiErrors.error(404, "not_found", notFound);
            case DONE, REPLAYED -> throw new IllegalStateException("Not an error: " + this);
        };
    }
}

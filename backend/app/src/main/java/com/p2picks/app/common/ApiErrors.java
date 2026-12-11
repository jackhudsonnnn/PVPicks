package com.p2picks.app.common;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

/**
 * Builds the API's uncacheable {@code {code, message}} error responses. {@code message} is always one plain sentence
 * a player can read, in the points language, saying what to do next: clients show it as is. {@code code} is for
 * programs (a client may branch on it, never reword it).
 */
public final class ApiErrors {
    private ApiErrors() {}

    public static final String SIGNED_OUT = "You're signed out. Sign in again to keep going.";
    public static final String UNREADABLE = "That request couldn't be read. Refresh the page and try again.";
    public static final String BAD_KEY = "This request is missing its retry key. Refresh the page and try again.";

    public static ResponseEntity<Map<String, String>> error(int status, String code, String message) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(Map.of("code", code, "message", message));
    }

    /** The 401 for a missing, expired or revoked session; the same text as the security filter's own 401. */
    public static ResponseEntity<Map<String, String>> unauthorized() {
        return error(401, "unauthorized", SIGNED_OUT);
    }

    /** The 400 for a write without a usable Idempotency-Key header. */
    public static ResponseEntity<Map<String, String>> badKey() {
        return error(400, "bad_idempotency_key", BAD_KEY);
    }

    /** The 400 for a page cursor this server didn't hand out, or one from a list that has changed. */
    public static ResponseEntity<Map<String, String>> badCursor() {
        return error(400, "bad_cursor", "This list changed. Refresh it and try again.");
    }

    /**
     * The 400 for a request this server can't read: a malformed body, a body sent to a write that takes none, a
     * missing field. Only a stale or broken client sends one, so the fix is always a refresh.
     */
    public static ResponseEntity<Map<String, String>> unreadable() {
        return error(400, "bad_request", UNREADABLE);
    }

    /** "in 40 seconds", "in 5 minutes", "in 3 hours": whole units, rounded up, so the wait is never short. */
    public static String in(long seconds) {
        if (seconds < 60) return "in " + plural(seconds, "second");
        if (seconds < 3600) return "in " + plural((seconds + 59) / 60, "minute");
        return "in " + plural((seconds + 3599) / 3600, "hour");
    }

    private static String plural(long count, String unit) {
        return count + " " + unit + (count == 1 ? "" : "s");
    }

    /** The 409 for an Idempotency-Key already used by a different request. */
    public static ResponseEntity<Map<String, String>> keyReused() {
        return error(409, "conflict", WriteOutcome.KEY_REUSED);
    }
}

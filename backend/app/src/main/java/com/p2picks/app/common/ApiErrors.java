package com.p2picks.app.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
    public static final String BLOCKED = "That request was blocked. Refresh the page and try again.";
    public static final String TOO_LARGE = "That's too much to send at once. Shorten it and try again.";

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Writes an error straight to the servlet response, for the filters that answer before any controller runs
     * (session, origin, CSRF, size and rate checks). Same body and headers as {@link #error}.
     */
    public static void write(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JSON.writeValueAsString(JSON.createObjectNode().put("code", code).put("message", message)));
    }

    public static ResponseEntity<Map<String, String>> error(int status, String code, String message) {
        return ResponseEntity.status(status)
                .body(Map.of("code", code, "message", message));
    }

    /** The 401 for a missing, expired or revoked session; the same text as the security filter's own 401. */
    public static ResponseEntity<Map<String, String>> unauthorized() {
        return error(401, "unauthorized", SIGNED_OUT);
    }

    /** The 400 for a page cursor this server didn't hand out, or one from a list that has changed. */
    public static ResponseEntity<Map<String, String>> badCursor() {
        return error(400, "bad_cursor", "This list changed. Refresh it and try again.");
    }

    /**
     * The 400 for a request this server can't read: a malformed body or a missing field. Only a stale or broken client sends one, so the fix is always a refresh.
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

}

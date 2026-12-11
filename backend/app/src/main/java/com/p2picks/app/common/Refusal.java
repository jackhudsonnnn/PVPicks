package com.p2picks.app.common;

/**
 * A write the rules refuse, with the API's answer: its status, {@code code} and the message shown to the player.
 * Thrown inside the write's transaction, it rolls it back; {@code ApiErrorHandlers} answers it. A rule that's
 * refused in several places is a named subclass beside the rule that throws it, so the rule and its message live
 * together. The message is one plain sentence in the points language that says what to do next.
 */
public class Refusal extends RuntimeException {
    private final int status;
    private final String code;
    private final long retryAfterSeconds;

    public Refusal(int status, String code, String message) {
        this(status, code, message, 0);
    }

    private Refusal(int status, String code, String message, long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    /** A 429 for a limit: the message ends with when to try again, and Retry-After says it in seconds. */
    public static Refusal tooMany(String code, String reason, long retryAfterSeconds) {
        long seconds = Math.max(1, retryAfterSeconds);
        return new Refusal(429, code, reason + " Try again " + ApiErrors.in(seconds) + ".", seconds);
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    /** Seconds until a refused limit lets the write through; 0 for refusals that aren't limits. */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}

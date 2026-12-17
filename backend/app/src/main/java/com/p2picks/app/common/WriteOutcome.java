package com.p2picks.app.common;

/**
 * How an authenticated, idempotent write ended: done, or a replay of a retry key that already succeeded (answered the
 * same way, without doing it again). A write that can't go ahead throws instead: a {@link Refusal} (404, 403, 409 for a
 * reused key, or the rule's own) or a signed-out 401 from {@code MutationAuthentication}.
 */
public enum WriteOutcome { DONE, REPLAYED }

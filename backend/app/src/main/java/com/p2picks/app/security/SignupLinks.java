package com.p2picks.app.security;

import java.util.Optional;
import java.util.UUID;

/**
 * The share link someone opened before asking to join (domain rules, "Share links"), so waiting for the admin doesn't
 * use up its 7 days. The {@code social} module owns share links and implements this; sign-up only names one.
 */
public interface SignupLinks {
    /** The id of the link with this token, held until the transaction ends; empty when it doesn't work anymore. */
    Optional<UUID> opened(UUID token);

    /** Starts the link's 7 days again, unless someone used it meanwhile. */
    void restart(UUID linkId);
}

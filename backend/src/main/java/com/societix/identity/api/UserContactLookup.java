package com.societix.identity.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Resolves where a user can be contacted on external channels (task 18.1; Req 15.3). Used by the
 * notification module, which may depend on identity (never the reverse).
 */
public interface UserContactLookup {

    /**
     * @return the user's email address if the account exists, is active, and the address is
     *     verified; empty otherwise (no message is sent to an unverified address)
     */
    Optional<String> verifiedEmail(UUID userId);
}

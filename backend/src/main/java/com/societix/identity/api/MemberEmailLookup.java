package com.societix.identity.api;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Resolves emails to active members of one Society for bulk workflows such as the resident data
 * import (task 39.2; Req 5.1). Read-only; never reveals accounts outside the given Society and
 * never creates accounts. Every method takes the society id explicitly.
 */
public interface MemberEmailLookup {

    /**
     * @return a map from lower-cased email to user id, for those of {@code emails} that belong to an
     *     active account holding an active membership in the society; other emails are absent
     */
    Map<String, UUID> activeMembersByEmail(UUID societyId, Collection<String> emails);
}
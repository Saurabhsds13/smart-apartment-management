package com.societix.resident.api;

import java.util.UUID;

/**
 * Unprivileged, tenant-scoped check used by other modules (e.g. maintenance, task 20.1; Req 7.2)
 * to ask whether a user currently occupies a flat. Answers only for the CURRENT Society: a flat of
 * another Society is never associated.
 */
public interface FlatAssociationCheck {

    /** @return whether {@code userId} holds an active association with {@code flatId} in the current Society */
    boolean isActivelyAssociated(UUID flatId, UUID userId);
}

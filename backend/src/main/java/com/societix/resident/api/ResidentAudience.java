package com.societix.resident.api;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Read-only lookups of ACTIVE resident associations in the CURRENT Society, for other modules
 * that address residents (announcement targeting and fan-out, task 19.1; Req 6.3-6.5, 6.7).
 *
 * <p>Every method is scoped to the server-derived Tenant_Context; flats of another Society simply
 * match nothing. These lookups perform no permission check of their own: the calling module
 * authorizes its operation first and only then asks who is in scope.
 */
public interface ResidentAudience {

    /** Distinct user ids with at least one active association in the current Society. */
    Set<UUID> activeResidentUserIds();

    /** Distinct user ids actively associated with any of {@code flatIds} (empty input: empty set). */
    Set<UUID> activeResidentUserIds(Collection<UUID> flatIds);

    /** Ids of the flats {@code userId} is actively associated with in the current Society. */
    Set<UUID> activeFlatIdsOf(UUID userId);
}

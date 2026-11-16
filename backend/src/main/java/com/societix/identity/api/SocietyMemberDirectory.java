package com.societix.identity.api;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Minimal, read-only view of a Society's members for other modules (task 16.1; Req 5.1-5.3).
 * Used by the resident module to check that a user being associated with a flat belongs to the
 * same Society, and to show names in the resident directory. Every method takes the society id
 * explicitly and never reveals users outside that Society. Identity never depends on its callers.
 */
public interface SocietyMemberDirectory {

    /** Display details of a member; no credentials or security state. */
    record MemberSummary(UUID userId, String fullName, String email) {
    }

    /** @return whether the user is an active account holding an active membership in the society */
    boolean isActiveMember(UUID societyId, UUID userId);

    /**
     * @return whether the user is an active account holding an active membership with {@code role}
     *     in the society (e.g. Maintenance_Staff for assignment, task 20.1; Req 7.3, 7.4)
     */
    boolean hasActiveRole(UUID societyId, UUID userId, MembershipRole role);

    /**
     * @return summaries for those of {@code userIds} that hold (or held) a membership in the
     *     society; other ids are simply absent from the map
     */
    Map<UUID, MemberSummary> summaries(UUID societyId, Collection<UUID> userIds);

    /**
     * @return ids of active members of the society whose name or email contains {@code query}
     *     (case-insensitive), at most {@code limit} of them
     */
    Set<UUID> searchActiveMembers(UUID societyId, String query, int limit);
}

package com.societix.identity.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * SPI through which the privacy module (task 36.1; Req 18.5, 18.6, 25.3) reads, corrects, and
 * erases the personal data the identity module holds about a Society member. Every method takes the
 * society id explicitly and only acts on a user who holds or held a membership in that Society. The
 * caller has already authorized the operation.
 *
 * <p>LEGAL-REVIEW-PENDING: capability only (RD10, OQ10).
 */
public interface MemberPersonalData {

    /** The identity data held about a member. No credentials or security state. */
    record Export(UUID userId, String fullName, String email, boolean emailVerified,
                  List<String> rolesInSociety) {
    }

    /** Outcome of an erasure. */
    record ErasureResult(boolean accountAnonymized, int membershipsEnded) {
    }

    /** @return the member's identity data, or empty if the user has no membership in the society */
    Optional<Export> export(UUID societyId, UUID userId);

    /**
     * Replaces the member's display name.
     *
     * @return {@code false} if the user has no membership in the society
     */
    boolean correctFullName(UUID societyId, UUID userId, String fullName);

    /**
     * Ends the member's memberships in the society. If the member has no active membership in any
     * other Society, the account itself is anonymized (name and email replaced, password and
     * verification removed, account disabled). The account id is kept, so records that reference it
     * (invoices, payments, audit entries) stay intact.
     *
     * @return the outcome, or empty if the user has no membership in the society
     * @throws com.societix.common.api.ConflictException if the user is a Platform_Admin
     */
    Optional<ErasureResult> erase(UUID societyId, UUID userId);
}

package com.societix.privacy.api;

import java.util.List;
import java.util.UUID;

/**
 * Privacy notice, consent and lawful-ground records (task 36.1; Req 25.1, 25.2). Scope comes from
 * the session. A member records and withdraws only their own consent. LEGAL-REVIEW-PENDING.
 */
public interface ConsentService {

    /** @return the privacy notice in force and its processing purposes */
    PrivacyNotice notice();

    /**
     * Records the signed-in member's consent (or the lawful ground) for {@code purpose}, against the
     * notice version they were shown. Re-recording after a withdrawal grants it again.
     *
     * @throws com.societix.common.api.ValidationException if the purpose is missing or the notice
     *     version is not the current one
     */
    ConsentView record(ProcessingPurpose purpose, String noticeVersion);

    /**
     * Withdraws the signed-in member's consent for a consent-based purpose.
     *
     * @throws com.societix.common.api.ValidationException if the purpose does not rest on consent
     * @throws com.societix.common.api.NotFoundException if no consent was recorded
     */
    ConsentView withdraw(ProcessingPurpose purpose);

    /** @return the signed-in member's consent records */
    List<ConsentView> listMine();

    /**
     * @return a member's consent records; requires the privacy-request handling permission
     * @throws com.societix.authorization.api.AuthorizationException if the actor lacks it
     */
    List<ConsentView> listFor(UUID userId);

    /**
     * Whether processing {@code userId}'s data for {@code purpose} has a valid basis: a granted
     * consent for a consent-based purpose, or the purpose's stated non-consent ground otherwise.
     * Arms the tenant scope itself and applies no actor check, so other modules can call it.
     */
    boolean isProcessingPermitted(UUID userId, ProcessingPurpose purpose);
}
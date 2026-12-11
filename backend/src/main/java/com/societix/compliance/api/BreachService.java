package com.societix.compliance.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Personal-data breach response records (task 36.2; Req 25.6). Requires
 * {@code PRIVACY_REQUEST_HANDLE}. A Society_Admin acts only on their own Society's breaches; a
 * Platform_Admin may record platform-wide (null society) or any society's breach.
 * LEGAL-REVIEW-PENDING (RD10, OQ10).
 */
public interface BreachService {

    /**
     * Records a breach. {@code societyId} is honoured only for a Platform_Admin (null means
     * platform-wide); a Society_Admin's breach is always their own Society.
     */
    BreachRecordView record(UUID societyId, OffsetDateTime detectedAt, String summary);

    /** Marks that affected parties were notified, at the server time. Once only. */
    BreachRecordView markNotified(UUID id);

    /** Breaches visible to the actor, newest detection first. */
    List<BreachRecordView> list();
}
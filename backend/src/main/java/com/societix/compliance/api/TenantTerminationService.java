package com.societix.compliance.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Export and deletion of a terminated Society's personal data (task 36.2; Req 25.9). Platform_Admin
 * only (platform scope of {@code PRIVACY_REQUEST_HANDLE}). A Society is eligible only once it is
 * suspended (its tenancy ended); both operations are audited with the operator's reason.
 * LEGAL-REVIEW-PENDING (RD10, OQ10).
 */
public interface TenantTerminationService {

    /** The export: section name to records, plus when it was produced. */
    record TenantDataExport(UUID societyId, OffsetDateTime exportedAt,
                            Map<String, List<Map<String, Object>>> sections) {
    }

    /** Rows removed per section. The audit trail is never deleted. */
    record DeletionResult(UUID societyId, Map<String, Integer> deletedBySection) {
    }

    TenantDataExport exportSocietyData(UUID societyId, String reason);

    /** Deletes after an export; {@code exportAcknowledged} must be true. */
    DeletionResult deleteSocietyData(UUID societyId, String reason, boolean exportAcknowledged);
}
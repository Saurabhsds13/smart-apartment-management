package com.societix.compliance.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A recorded personal-data breach; {@code societyId} is null for a platform-wide breach. */
public record BreachRecordView(
        UUID id,
        UUID societyId,
        OffsetDateTime detectedAt,
        String summary,
        OffsetDateTime notifiedAt,
        OffsetDateTime createdAt) {
}
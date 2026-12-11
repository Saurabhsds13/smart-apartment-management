package com.societix.compliance.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A processor/vendor relationship; {@code societyId} is null for a platform-level one. */
public record ProcessorRecordView(
        UUID id, UUID societyId, String vendor, String purpose, OffsetDateTime createdAt) {
}
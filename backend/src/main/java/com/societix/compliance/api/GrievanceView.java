package com.societix.compliance.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A grievance as shown to its raiser or a handler. */
public record GrievanceView(
        UUID id,
        UUID raisedByUserId,
        String details,
        GrievanceStatus status,
        String resolutionNote,
        UUID handledByUserId,
        OffsetDateTime handledAt,
        OffsetDateTime createdAt) {
}
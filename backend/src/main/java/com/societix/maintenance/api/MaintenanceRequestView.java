package com.societix.maintenance.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A maintenance request as exposed over the API (task 20.1; Req 7.1-7.6). {@code flatId == null}
 * means the request is about a common area. Carries no society id: scope is server-derived.
 */
public record MaintenanceRequestView(
        UUID id,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        boolean commonArea,
        UUID requestedByUserId,
        String requestedByName,
        String description,
        MaintenanceStatus status,
        UUID assigneeUserId,
        String assigneeName,
        OffsetDateTime createdAt,
        OffsetDateTime statusUpdatedAt,
        OffsetDateTime resolvedAt,
        long version) {
}

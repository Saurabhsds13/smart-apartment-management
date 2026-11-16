package com.societix.facilitybooking.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A facility of the current Society as shown to members (Req 12.1). Carries no society id: tenant
 * scope is server-derived and not part of the wire contract (BR1).
 */
public record FacilityView(
        UUID id,
        String name,
        ApprovalPolicy approvalPolicy,
        int capacity,
        BookableWindow bookableWindow,
        boolean active,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}

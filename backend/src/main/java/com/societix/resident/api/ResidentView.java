package com.societix.resident.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A resident association as exposed over the API. {@code endAt == null} means active; ended
 * associations are history and are never deleted (Req 5.5, BR8).
 */
public record ResidentView(
        UUID id,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        UUID userId,
        String fullName,
        String email,
        ResidentRelation relation,
        UUID parentAssociationId,
        OffsetDateTime startAt,
        OffsetDateTime endAt,
        boolean active) {
}

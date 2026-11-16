package com.societix.facilitybooking.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Read model of a booking (task 29.2). Times are UTC instants; clients render them in IST. */
public record BookingView(
        UUID id,
        UUID facilityId,
        String facilityName,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        UUID requestedByUserId,
        OffsetDateTime startAt,
        OffsetDateTime endAt,
        int attendees,
        BookingStatus status,
        UUID decidedByUserId,
        OffsetDateTime decidedAt,
        UUID cancelledByUserId,
        OffsetDateTime cancelledAt,
        UUID noShowRecordedByUserId,
        OffsetDateTime noShowRecordedAt,
        OffsetDateTime createdAt,
        long version) {
}

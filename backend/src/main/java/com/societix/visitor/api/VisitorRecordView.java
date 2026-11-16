package com.societix.visitor.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A visitor record of the current Society, as exposed over the API (task 27.1; Req 10.1-10.6).
 * All timestamps are server-recorded. {@code flatId} (with its display identifier and building)
 * is null for a visit not linked to a flat (Req 10.3). {@code decision}/{@code decisionAt} stay
 * null until a resident decides (Req 11.2, task 27.2). {@code version} supports optimistic locking.
 */
public record VisitorRecordView(
        UUID id,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        String visitorName,
        String contact,
        VisitorStatus status,
        OffsetDateTime entryAt,
        UUID entryRecordedByUserId,
        OffsetDateTime exitAt,
        UUID exitRecordedByUserId,
        VisitDecision decision,
        OffsetDateTime decisionAt,
        long version) {
}
